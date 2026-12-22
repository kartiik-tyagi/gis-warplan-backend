package com.gis.warplan.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapViewDefaults;
import com.gis.warplan.repository.GisServerRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.service.geoserver.GeoServerException;
import com.gis.warplan.service.geoserver.GeoServerRestClient;
import com.gis.warplan.web.BadRequestException;

/**
 * DEM checks and height-grid reads for radar / SAGW preview.
 * A layer is a DEM when GeoServer stores it as a coverage and a sample returns a number.
 */
@Service
public class DemLayerService {

    private static final Logger log = LogManager.getLogger(DemLayerService.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private static final int GRID_SIZE = 72;

    private final MapLayerRepository layers;
    private final GisServerRepository servers;
    private final MapCatalogService catalog;
    private final GeoServerConnectionService connections;
    private final GeoServerRestClient geoserver;
    private final MapElevationService elevation;
    private final Map<Long, CachedVerification> verifications = new java.util.concurrent.ConcurrentHashMap<>();

    public DemLayerService(MapLayerRepository layers, GisServerRepository servers, MapCatalogService catalog,
            GeoServerConnectionService connections, GeoServerRestClient geoserver, MapElevationService elevation) {
        this.layers = layers;
        this.servers = servers;
        this.catalog = catalog;
        this.connections = connections;
        this.geoserver = geoserver;
        this.elevation = elevation;
    }

    public record Verification(boolean ok, String message, Long layerId, String label, Double sampleM) {
    }

    private record CachedVerification(java.time.Instant changedAt, Verification result) {
    }

    @Transactional(readOnly = true)
    public Verification verify(Long layerId) {
        if (layerId == null) {
            return new Verification(false, "Choose a DEM layer.", null, null, null);
        }
        MapLayer layer = layers.findById(layerId).orElse(null);
        if (layer == null) {
            return new Verification(false, "Map layer not found.", layerId, null, null);
        }
        if (!layer.isActive()) {
            return remember(layer, new Verification(false, "The layer is not active.", layer.getId(), layer.getLabel(), null));
        }
        if (!MapElevationService.isElevationCandidate(layer)) {
            return remember(layer, new Verification(false, "Mark this raster as elevation before using it for height.",
                    layer.getId(), layer.getLabel(), null));
        }
        CachedVerification cached = verifications.get(layerId);
        if (cached != null && layer.getUpdatedAt() != null && layer.getUpdatedAt().equals(cached.changedAt())) {
            return cached.result();
        }
        GisServer server = servers.findById(layer.getGisServerId()).orElse(null);
        if (server == null || !server.isEnabled() || server.getWmsUrl() == null || server.getWmsUrl().isBlank()) {
            return new Verification(false, "The GIS server for this layer is not available.", layer.getId(),
                    layer.getLabel(), null);
        }
        try {
            if (!geoserver.isCoverage(connections.connectionFor(server), layer.getWmsLayers())) {
                return new Verification(false, "This layer is not a raster coverage.", layer.getId(), layer.getLabel(),
                        null);
            }
        } catch (RuntimeException exception) {
            return new Verification(false, "GeoServer could not confirm that this layer is a coverage.", layer.getId(),
                    layer.getLabel(), null);
        }
        double[] sampleAt = samplePoint(layer, server);
        MapViewDefaults view = catalog.getViewDefaults();
        MapElevationService.Sample sample = elevation.sampleLayer(layer, server, sampleAt[1], sampleAt[0],
                view.getElevationAttribute(), view.isElevationPositiveUp());
        Double height = MapElevationService.heightMeters(sample);
        if (height == null) {
            return new Verification(false, "This layer did not return a numeric height sample.", layer.getId(),
                    layer.getLabel(), null);
        }
        return remember(layer, new Verification(true, "This layer returned DEM height data.", layer.getId(), layer.getLabel(), height));
    }

    private Verification remember(MapLayer layer, Verification result) {
        verifications.put(layer.getId(), new CachedVerification(layer.getUpdatedAt(), result));
        return result;
    }

    @Transactional(readOnly = true)
    public void requireDem(Long layerId) {
        Verification result = verify(layerId);
        if (!result.ok()) {
            throw new BadRequestException(result.message());
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listVerified() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (MapLayer layer : layers.findByActiveTrueOrderBySortOrderAscIdAsc()) {
            if (!MapElevationService.isElevationCandidate(layer)) {
                continue;
            }
            if ("coverage".equals(layer.getLayerKind()) || Boolean.TRUE.equals(layer.getElevationRaster())) {
                Map<String, Object> stored = new LinkedHashMap<>();
                stored.put("id", layer.getId());
                stored.put("code", layer.getCode());
                stored.put("label", layer.getLabel());
                stored.put("sampleM", null);
                rows.add(stored);
                continue;
            }
            Verification result = verify(layer.getId());
            if (!result.ok()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", layer.getId());
            row.put("code", layer.getCode());
            row.put("label", layer.getLabel());
            row.put("sampleM", result.sampleM());
            rows.add(row);
        }
        return rows;
    }

    @Transactional(readOnly = true)
    public HeightGrid readGrid(Long layerId, double latitude, double longitude, double rangeM) {
        MapLayer layer = layers.findById(layerId).orElse(null);
        GisServer server = layer == null ? null : servers.findById(layer.getGisServerId()).orElse(null);
        if (layer == null || server == null || !layer.isActive() || !server.isEnabled() || server.getWmsUrl() == null) {
            return null;
        }
        double padLat = Math.max(0.02, rangeM / 111_320d);
        double cos = Math.max(0.2, Math.cos(Math.toRadians(latitude)));
        double padLon = Math.max(0.02, rangeM / (111_320d * cos));
        double west = longitude - padLon;
        double south = latitude - padLat;
        double east = longitude + padLon;
        double north = latitude + padLat;
        String wcs = com.gis.warplan.service.geoserver.GeoServerServiceAddresses.resolve(server, layer.getWmsLayers()).wcsUrl();
        if (wcs == null || wcs.isBlank()) {
            wcs = wcsUrl(server.getWmsUrl());
        }
        if (wcs == null) {
            return null;
        }
        String join = wcs.contains("?") ? "&" : "?";
        String coverageId = layer.getWmsLayers();
        String geotiff = wcs + join
                + "SERVICE=WCS&VERSION=2.0.1&REQUEST=GetCoverage"
                + "&COVERAGEID=" + encode(coverageId)
                + "&FORMAT=" + encode("image/tiff")
                + "&SUBSETTINGCRS=" + encode("http://www.opengis.net/def/crs/EPSG/0/4326")
                + "&SUBSET=" + encode("Long(" + west + "," + east + ")")
                + "&SUBSET=" + encode("Lat(" + south + "," + north + ")")
                + "&SCALESIZE=" + encode("i(" + GRID_SIZE + "),j(" + GRID_SIZE + ")");
        String nativeCrs = layer.getNativeCrs() == null ? "" : layer.getNativeCrs();
        String nativeSubset = nativeCoverageUrl(wcs, join, coverageId, nativeCrs, west, south, east, north);
        String arcgrid = wcs + join
                + "SERVICE=WCS&VERSION=1.0.0&REQUEST=GetCoverage"
                + "&COVERAGE=" + encode(layer.getWmsLayers())
                + "&CRS=EPSG:4326&RESPONSE_CRS=EPSG:4326"
                + "&BBOX=" + west + "," + south + "," + east + "," + north
                + "&WIDTH=" + GRID_SIZE + "&HEIGHT=" + GRID_SIZE
                + "&FORMAT=ArcGrid";
        try {
            MapViewDefaults view = catalog.getViewDefaults();
            HeightGrid grid = null;
            if (!CoverageCrs.geographic(nativeCrs) && nativeSubset != null) {
                grid = readCoverage(nativeSubset, view.isElevationPositiveUp());
            }
            if (grid == null) {
                grid = readCoverage(geotiff, view.isElevationPositiveUp());
            }
            if (grid == null && nativeSubset != null) {
                grid = readCoverage(nativeSubset, view.isElevationPositiveUp());
            }
            if (grid == null) {
                grid = readCoverage(arcgrid, view.isElevationPositiveUp());
            }
            return grid;
        } catch (Exception exception) {
            log.warn("map.dem.wcs failed reason={}", exception.getMessage());
            return null;
        }
    }

    private HeightGrid readCoverage(String url, boolean positiveUp) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body() == null) {
            log.warn("map.dem.wcs status={}", response.statusCode());
            return null;
        }
        HeightGrid geotiff = GeoTiffParser.parse(response.body(), positiveUp);
        if (geotiff != null) {
            return geotiff;
        }
        return ArcGridParser.parse(new String(response.body(), StandardCharsets.UTF_8), positiveUp);
    }

    static String nativeCoverageUrl(String wcs, String join, String coverageId, String nativeCrs, double west,
            double south, double east, double north) {
        String code = CoverageCrs.epsg(nativeCrs);
        double[] window = CoverageCrs.nativeWindow(nativeCrs, west, south, east, north);
        if (code.isBlank() || window == null) {
            return null;
        }
        boolean geographic = CoverageCrs.geographic(nativeCrs);
        String axisX = geographic ? "Long" : "E";
        String axisY = geographic ? "Lat" : "N";
        return wcs + join
                + "SERVICE=WCS&VERSION=2.0.1&REQUEST=GetCoverage"
                + "&COVERAGEID=" + encode(coverageId)
                + "&FORMAT=" + encode("image/tiff")
                + "&SUBSETTINGCRS=" + encode("http://www.opengis.net/def/crs/EPSG/0/" + code)
                + "&SUBSET=" + encode(axisX + "(" + window[0] + "," + window[2] + ")")
                + "&SUBSET=" + encode(axisY + "(" + window[1] + "," + window[3] + ")")
                + "&SCALESIZE=" + encode("i(" + GRID_SIZE + "),j(" + GRID_SIZE + ")");
    }

    static String wcsUrl(String wmsUrl) {
        if (wmsUrl == null || wmsUrl.isBlank()) {
            return null;
        }
        String base = wmsUrl.trim();
        int query = base.indexOf('?');
        if (query >= 0) {
            base = base.substring(0, query);
        }
        String lower = base.toLowerCase(Locale.ROOT);
        int wms = lower.lastIndexOf("/wms");
        if (wms >= 0) {
            return base.substring(0, wms) + "/wcs" + base.substring(wms + 4);
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/wcs";
    }

    private double[] samplePoint(MapLayer layer, GisServer server) {
        if (layer.getWest() != null && layer.getSouth() != null && layer.getEast() != null && layer.getNorth() != null) {
            return new double[] {
                    (layer.getWest() + layer.getEast()) / 2d,
                    (layer.getSouth() + layer.getNorth()) / 2d
            };
        }
        try {
            double[] box = geoserver.latLonBounds(connections.connectionFor(server), layer.getWmsLayers());
            return new double[] { (box[0] + box[2]) / 2d, (box[1] + box[3]) / 2d };
        } catch (GeoServerException exception) {
            MapViewDefaults view = catalog.getViewDefaults();
            return new double[] { view.getCenterLon(), view.getCenterLat() };
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
