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
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.repository.GisServerRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.service.geoserver.GeoServerServiceAddresses;

/**
 * Attributes under one map point. Requests stay on the server so GeoServer
 * credentials are not sent to the browser.
 */
@Service
public class MapFeatureInfoService {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private final MapLayerRepository layers;
    private final GisServerRepository servers;
    private final ObjectMapper json;

    public MapFeatureInfoService(MapLayerRepository layers, GisServerRepository servers, ObjectMapper json) {
        this.layers = layers;
        this.servers = servers;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> read(double latitude, double longitude, String layerIds, Long sideId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Long> ids = parseIds(layerIds);
        if (ids.isEmpty()) {
            return rows;
        }
        int kept = 0;
        for (Long layerId : ids) {
            if (kept >= 8) {
                break;
            }
            MapLayer layer = layerId == null ? null : layers.findById(layerId).orElse(null);
            if (layer == null || !layer.isActive() || Boolean.FALSE.equals(layer.getQueryable())) {
                continue;
            }
            if (!MapCatalogService.allowedForSide(layer.getSideIds(), sideId)) {
                continue;
            }
            if (!MapElevationService.covers(layer, latitude, longitude)) {
                continue;
            }
            GisServer server = servers.findById(layer.getGisServerId()).orElse(null);
            if (server == null || !server.isEnabled()) {
                continue;
            }
            Map<String, Object> hit = query(server, layer, latitude, longitude, sideId);
            if (hit != null) {
                rows.add(hit);
                kept++;
            }
        }
        return rows;
    }

    private Map<String, Object> query(GisServer server, MapLayer layer, double latitude, double longitude, Long sideId) {
        var addresses = GeoServerServiceAddresses.resolve(server, layer.getWmsLayers());
        if (addresses.wmsUrl() == null || addresses.wmsUrl().isBlank()) {
            return null;
        }
        double pad = 0.01;
        String bbox = (longitude - pad) + "," + (latitude - pad) + "," + (longitude + pad) + "," + (latitude + pad);
        String url = addresses.wmsUrl() + (addresses.wmsUrl().contains("?") ? "&" : "?")
                + "SERVICE=WMS&VERSION=1.1.1&REQUEST=GetFeatureInfo"
                + "&LAYERS=" + encode(layer.getWmsLayers())
                + "&QUERY_LAYERS=" + encode(layer.getWmsLayers())
                + "&STYLES=&SRS=EPSG:4326&BBOX=" + encode(bbox)
                + "&WIDTH=101&HEIGHT=101&X=50&Y=50&FEATURE_COUNT=5&INFO_FORMAT=" + encode("application/json");
        if (layer.getCqlFilter() != null && !layer.getCqlFilter().isBlank()) {
            url += "&CQL_FILTER=" + encode(fillSide(layer.getCqlFilter(), sideId));
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body() == null) {
                return null;
            }
            JsonNode features = json.readTree(response.body()).path("features");
            if (!features.isArray() || features.isEmpty()) {
                return null;
            }
            List<Map<String, Object>> found = new ArrayList<>();
            for (JsonNode feature : features) {
                JsonNode properties = feature.path("properties");
                if (!properties.isObject()) {
                    continue;
                }
                Map<String, Object> values = new LinkedHashMap<>();
                properties.fields().forEachRemaining(entry -> {
                    if (entry.getValue() != null && !entry.getValue().isNull()) {
                        values.put(entry.getKey(), entry.getValue().isNumber()
                                ? entry.getValue().numberValue()
                                : entry.getValue().asText());
                    }
                });
                if (!values.isEmpty()) {
                    found.add(values);
                }
            }
            if (found.isEmpty()) {
                return null;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("layerId", layer.getId());
            row.put("code", layer.getCode());
            row.put("label", layer.getLabel());
            row.put("features", found);
            return row;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static List<Long> parseIds(String layerIds) {
        List<Long> ids = new ArrayList<>();
        if (layerIds == null || layerIds.isBlank()) {
            return ids;
        }
        for (String part : layerIds.split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // Skip values that are not catalog ids.
            }
        }
        return ids;
    }

    private static String fillSide(String template, Long sideId) {
        String value = template == null ? "" : template;
        return value.replace("{sideId}", sideId == null ? "" : String.valueOf(sideId));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
