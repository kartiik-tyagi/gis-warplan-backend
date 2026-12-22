package com.gis.warplan.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.service.geoserver.GeoServerServiceAddresses;
import com.gis.warplan.web.BadRequestException;

/**
 * Checks a layer CQL filter against stored attributes and GeoServer.
 */
@Service
public class MapCqlService {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private final MapCatalogService catalog;
    private final ObjectMapper json;

    public MapCqlService(MapCatalogService catalog, ObjectMapper json) {
        this.catalog = catalog;
        this.json = json;
    }

    public void requireValid(MapLayer layer) {
        if (layer == null || layer.getCqlFilter() == null || layer.getCqlFilter().isBlank()) {
            return;
        }
        String cql = layer.getCqlFilter().replace("{sideId}", "1").replace("{sideCode}", "BLUE");
        rejectUnknownAttribute(layer, cql);
        GisServer server = catalog.findServer(layer.getGisServerId());
        if (server == null) {
            return;
        }
        var addresses = GeoServerServiceAddresses.resolve(server, layer.getWmsLayers());
        if (addresses.wmsUrl() == null || addresses.wmsUrl().isBlank()) {
            return;
        }
        String url = addresses.wmsUrl() + (addresses.wmsUrl().contains("?") ? "&" : "?")
                + "SERVICE=WMS&VERSION=1.1.1&REQUEST=GetMap&LAYERS=" + encode(layer.getWmsLayers())
                + "&STYLES=&FORMAT=" + encode("image/png")
                + "&TRANSPARENT=TRUE&SRS=EPSG:4326&BBOX=0,0,1,1&WIDTH=8&HEIGHT=8&CQL_FILTER=" + encode(cql);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
            HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
            byte[] bytes = response.body() == null ? new byte[0] : response.body();
            String contentType = response.headers().firstValue("content-type").orElse("");
            boolean image = contentType.contains("image") || (bytes.length > 4 && bytes[0] == (byte) 0x89 && bytes[1] == 'P');
            if (!image) {
                String body = new String(bytes, StandardCharsets.UTF_8);
                String message = exceptionText(body);
                throw new BadRequestException(message, Map.of("cqlFilter", message));
            }
        } catch (BadRequestException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // A temporary GeoServer failure should not block saving a filter that attributes already allow.
        }
    }

    private void rejectUnknownAttribute(MapLayer layer, String cql) {
        if (layer.getAttributesJson() == null || layer.getAttributesJson().isBlank()) {
            return;
        }
        try {
            JsonNode attributes = json.readTree(layer.getAttributesJson());
            if (!attributes.isArray() || attributes.isEmpty()) {
                return;
            }
            java.util.Set<String> names = new java.util.HashSet<>();
            for (JsonNode attribute : attributes) {
                String name = attribute.path("name").asText("");
                if (!name.isBlank()) {
                    names.add(name.toLowerCase(Locale.ROOT));
                }
            }
            String scanned = cql.replaceAll("'([^']|'')*'", " ");
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*").matcher(scanned);
            java.util.Set<String> reserved = java.util.Set.of("and", "or", "not", "like", "ilike", "in", "is", "null",
                    "between", "true", "false", "include", "exclude");
            while (matcher.find()) {
                String token = matcher.group();
                if (reserved.contains(token.toLowerCase(Locale.ROOT)) || token.chars().allMatch(Character::isDigit)) {
                    continue;
                }
                if (!names.contains(token.toLowerCase(Locale.ROOT))) {
                    throw new BadRequestException("CQL uses an attribute that this layer does not have: " + token,
                            Map.of("cqlFilter", "Unknown attribute " + token + "."));
                }
            }
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ignored) {
            // Attribute JSON that cannot be read is checked by GeoServer instead.
        }
    }

    private static String exceptionText(String body) {
        if (body == null || body.isBlank()) {
            return "GeoServer rejected the CQL filter.";
        }
        int start = body.indexOf("ServiceException");
        String text = start >= 0 ? body.substring(start) : body;
        text = text.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return text.length() > 280 ? text.substring(0, 280) : text;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
