package com.gis.warplan.service.geoserver;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.gis.warplan.domain.GisServer;

/**
 * Remembers which layers each GeoServer advertises. Capabilities are read once
 * per server and reused until the catalog changes or the entry expires.
 */
@Component
public class GeoServerCapabilityCache {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final Pattern NAME = Pattern.compile("<(?:[\\w]+:)?(?:Name|Identifier)>([^<]+)</(?:[\\w]+:)?(?:Name|Identifier)>");
    private static final Pattern MATRIX = Pattern.compile("<(?:[\\w]+:)?TileMatrixSet>([^<]+)</");
    private static final Pattern FORMAT = Pattern.compile("<(?:[\\w]+:)?Format>(image/[^<]+)</");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    public record Snapshot(Set<String> wmsLayers, Set<String> queryableLayers, Set<String> wmtsLayers,
            Set<String> wmtsMatrixSets, Set<String> wmtsFormats, Set<String> wfsTypes, Set<String> wcsCoverages,
            boolean wms, boolean wmts, boolean wfs, boolean wcs, String error) {
    }

    private record Entry(Instant loadedAt, Snapshot snapshot) {
    }

    public Snapshot snapshot(GisServer server) {
        if (server == null || server.getId() == null) {
            return empty("GIS server is missing.");
        }
        String key = server.getId() + ":" + nullToEmpty(server.getWmsUrl()) + ":" + nullToEmpty(server.getWmtsUrl());
        Entry cached = cache.get(key);
        if (cached != null && cached.loadedAt().plus(TTL).isAfter(Instant.now())) {
            return cached.snapshot();
        }
        Snapshot loaded = load(server);
        cache.put(key, new Entry(Instant.now(), loaded));
        return loaded;
    }

    public void invalidate(Long serverId) {
        if (serverId == null) {
            cache.clear();
            return;
        }
        cache.keySet().removeIf(key -> key.startsWith(serverId + ":"));
    }

    public boolean advertises(Set<String> names, String qualified) {
        if (names == null || qualified == null || qualified.isBlank()) {
            return false;
        }
        if (names.contains(qualified)) {
            return true;
        }
        String shortName = GeoServerServiceAddresses.shortName(qualified);
        return names.contains(shortName);
    }

    private Snapshot load(GisServer server) {
        GeoServerServiceAddresses.Resolved addresses = GeoServerServiceAddresses.resolve(server, "probe:layer");
        Set<String> wms = new LinkedHashSet<>();
        Set<String> queryable = new LinkedHashSet<>();
        Set<String> wmts = new LinkedHashSet<>();
        Set<String> matrices = new LinkedHashSet<>();
        Set<String> formats = new LinkedHashSet<>();
        Set<String> wfs = new LinkedHashSet<>();
        Set<String> wcs = new LinkedHashSet<>();
        String error = null;
        boolean wmsOk = false;
        boolean wmtsOk = false;
        boolean wfsOk = false;
        boolean wcsOk = false;
        try {
            String xml = get(withQuery(addresses.wmsUrl(), "SERVICE=WMS&VERSION=1.3.0&REQUEST=GetCapabilities"));
            wmsOk = xml.contains("WMS_Capabilities") || xml.contains("WMT_MS_Capabilities");
            collectNames(xml, wms);
            collectQueryable(xml, queryable);
        } catch (RuntimeException ex) {
            error = ex.getMessage();
        }
        try {
            String xml = get(withQuery(addresses.wmtsUrl(), "SERVICE=WMTS&REQUEST=GetCapabilities"));
            wmtsOk = xml.toLowerCase(Locale.ROOT).contains("capabilities");
            collectNames(xml, wmts);
            collect(xml, MATRIX, matrices);
            collect(xml, FORMAT, formats);
        } catch (RuntimeException ex) {
            if (error == null) {
                error = ex.getMessage();
            }
        }
        try {
            String xml = get(withQuery(addresses.wfsUrl(), "SERVICE=WFS&VERSION=1.1.0&REQUEST=GetCapabilities"));
            wfsOk = xml.contains("WFS_Capabilities");
            collectNames(xml, wfs);
        } catch (RuntimeException ignored) {
            // WFS is optional. Attribute reads fall back when it is absent.
        }
        try {
            String xml = get(withQuery(addresses.wcsUrl(), "SERVICE=WCS&VERSION=2.0.1&REQUEST=GetCapabilities"));
            wcsOk = xml.contains("Capabilities");
            Matcher ids = Pattern.compile("<(?:[\\w]+:)?CoverageId>([^<]+)</").matcher(xml);
            while (ids.find()) {
                wcs.add(ids.group(1).trim());
            }
        } catch (RuntimeException ignored) {
            // WCS is optional.
        }
        return new Snapshot(wms, queryable, wmts, matrices, formats, wfs, wcs, wmsOk, wmtsOk, wfsOk, wcsOk, error);
    }

    private String get(String url) {
        if (url == null || url.isBlank()) {
            throw new GeoServerException("GeoServer service URL is not configured.", 400);
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new GeoServerException("GeoServer capabilities request failed (" + response.statusCode() + ").",
                        response.statusCode());
            }
            return response.body() == null ? "" : response.body();
        } catch (GeoServerException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GeoServerException("GeoServer capabilities request interrupted.", 408);
        } catch (Exception ex) {
            throw new GeoServerException("Could not read GeoServer capabilities: " + ex.getMessage(), 503);
        }
    }

    private static void collectNames(String xml, Set<String> into) {
        collect(xml, NAME, into);
    }

    private static void collect(String xml, Pattern pattern, Set<String> into) {
        Matcher matcher = pattern.matcher(xml == null ? "" : xml);
        while (matcher.find()) {
            String value = matcher.group(1).trim();
            if (!value.isBlank()) {
                into.add(value);
            }
        }
    }

    private static void collectQueryable(String xml, Set<String> into) {
        Matcher matcher = Pattern.compile("<Layer[^>]*queryable=\"(?:1|true)\"[^>]*>\\s*<(?:[\\w]+:)?Name>([^<]+)</",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(xml == null ? "" : xml);
        while (matcher.find()) {
            into.add(matcher.group(1).trim());
        }
    }

    private static String withQuery(String base, String query) {
        if (base == null || base.isBlank()) {
            return "";
        }
        return base + (base.contains("?") ? "&" : "?") + query;
    }

    private static Snapshot empty(String error) {
        return new Snapshot(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), false, false, false,
                false, error);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
