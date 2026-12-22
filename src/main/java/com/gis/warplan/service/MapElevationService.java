package com.gis.warplan.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapViewDefaults;
import com.gis.warplan.repository.GisServerRepository;
import com.gis.warplan.repository.MapLayerRepository;

/**
 * Land height and ocean depth from the elevation layer chosen in map settings.
 * The layer name is never assumed: an empty choice means there is no reading.
 */
@Service
public class MapElevationService {

    private static final Logger log = LogManager.getLogger(MapElevationService.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private final MapCatalogService catalog;
    private final MapLayerRepository layers;
    private final GisServerRepository servers;
    private final ObjectMapper json;

    public MapElevationService(MapCatalogService catalog, MapLayerRepository layers, GisServerRepository servers,
            ObjectMapper json) {
        this.catalog = catalog;
        this.layers = layers;
        this.servers = servers;
        this.json = json;
    }

    public record Sample(Double meters, String kind) {
    }

    @Transactional(readOnly = true)
    public Sample read(double latitude, double longitude) {
        return read(latitude, longitude, null);
    }

    @Transactional(readOnly = true)
    public Sample read(double latitude, double longitude, Long sideId) {
        if (latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            log.warn("map.elevation.rejected lat={} lon={}", latitude, longitude);
            return new Sample(null, null);
        }
        MapViewDefaults view;
        try {
            view = catalog.getViewDefaults();
        } catch (RuntimeException exception) {
            log.warn("map.elevation.unavailable reason={}", exception.getMessage());
            return new Sample(null, null);
        }
        MapLayer layer = chooseLayer(latitude, longitude, view.getElevationLayerId(), sideId);
        GisServer server = layer == null ? null : servers.findById(layer.getGisServerId()).orElse(null);
        if (layer == null || server == null || !server.isEnabled() || server.getWmsUrl() == null) {
            return new Sample(null, null);
        }
        return sampleLayer(layer, server, latitude, longitude, view.getElevationAttribute(), view.isElevationPositiveUp());
    }

    /** DEM covering the point. The configured elevation layer wins when it covers the point. */
    public MapLayer chooseLayer(double latitude, double longitude, Long preferredId) {
        return chooseLayer(latitude, longitude, preferredId, null);
    }

    public MapLayer chooseLayer(double latitude, double longitude, Long preferredId, Long sideId) {
        MapLayer preferred = preferredId == null ? null : layers.findById(preferredId).orElse(null);
        if (preferred != null && preferred.isActive() && covers(preferred, latitude, longitude)
                && isElevationCandidate(preferred)
                && MapCatalogService.allowedForSide(preferred.getSideIds(), sideId)) {
            return preferred;
        }
        MapLayer best = null;
        for (MapLayer layer : layers.findByActiveTrueOrderBySortOrderAscIdAsc()) {
            if (!isElevationCandidate(layer) || !covers(layer, latitude, longitude)
                    || !MapCatalogService.allowedForSide(layer.getSideIds(), sideId)) {
                continue;
            }
            if (best == null || finer(layer, best)) {
                best = layer;
            }
        }
        return best;
    }

    static boolean isElevationCandidate(MapLayer layer) {
        if (layer == null || Boolean.FALSE.equals(layer.getElevationRaster())) {
            return false;
        }
        if (Boolean.TRUE.equals(layer.getElevationRaster())) {
            return true;
        }
        if (!"coverage".equals(layer.getLayerKind())) {
            return false;
        }
        String text = ((layer.getWmsLayers() == null ? "" : layer.getWmsLayers()) + " "
                + (layer.getGsTitle() == null ? "" : layer.getGsTitle()) + " "
                + (layer.getLabel() == null ? "" : layer.getLabel())).toLowerCase(java.util.Locale.ROOT);
        return text.contains("dem") || text.contains("elevation") || text.contains("dted") || text.contains("height");
    }

    static boolean covers(MapLayer layer, double latitude, double longitude) {
        if (layer.getWest() == null || layer.getSouth() == null || layer.getEast() == null || layer.getNorth() == null) {
            return true;
        }
        return longitude >= layer.getWest() && longitude <= layer.getEast()
                && latitude >= layer.getSouth() && latitude <= layer.getNorth();
    }

    private static boolean finer(MapLayer candidate, MapLayer current) {
        Double left = candidate.getRasterResolutionM();
        Double right = current.getRasterResolutionM();
        if (left != null && right != null && !left.equals(right)) {
            return left < right;
        }
        if (left != null && right == null) {
            return true;
        }
        if (left == null && right != null) {
            return false;
        }
        return candidate.getSortOrder() > current.getSortOrder();
    }

    public Sample sampleLayer(MapLayer layer, GisServer server, double latitude, double longitude, String attribute,
            boolean positiveUp) {
        if (layer == null || server == null || server.getWmsUrl() == null) {
            return new Sample(null, null);
        }
        var addresses = com.gis.warplan.service.geoserver.GeoServerServiceAddresses.resolve(server, layer.getWmsLayers());
        Double value = query(addresses.wmsUrl(), layer.getWmsLayers(), latitude, longitude, attribute);
        if (value == null) {
            return new Sample(null, null);
        }
        return classify(value, positiveUp);
    }

    public static Sample classify(double value, boolean positiveUp) {
        if (positiveUp) {
            if (value < 0) {
                return new Sample(Math.abs(value), "depth");
            }
            return new Sample(value, "height");
        }
        if (value > 0) {
            return new Sample(value, "depth");
        }
        return new Sample(Math.abs(value), "height");
    }

    public static Double heightMeters(Sample sample) {
        if (sample == null || sample.meters() == null) {
            return null;
        }
        if ("depth".equals(sample.kind())) {
            return -Math.abs(sample.meters());
        }
        return sample.meters();
    }

    private Double query(String wmsUrl, String layerName, double latitude, double longitude, String attribute) {
        double pad = 0.02;
        String bbox = (longitude - pad) + "," + (latitude - pad) + "," + (longitude + pad) + "," + (latitude + pad);
        String url = wmsUrl + (wmsUrl.contains("?") ? "&" : "?")
                + "SERVICE=WMS&VERSION=1.1.1&REQUEST=GetFeatureInfo"
                + "&LAYERS=" + encode(layerName)
                + "&QUERY_LAYERS=" + encode(layerName)
                + "&STYLES=&SRS=EPSG:4326&BBOX=" + encode(bbox)
                + "&WIDTH=101&HEIGHT=101&X=50&Y=50&FEATURE_COUNT=1&INFO_FORMAT=" + encode("application/json");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("map.elevation.upstream status={}", response.statusCode());
                return null;
            }
            return numberFrom(response.body(), attribute);
        } catch (Exception exception) {
            log.warn("map.elevation.upstream_failed reason={}", exception.getMessage());
            return null;
        }
    }

    private Double numberFrom(String body, String attribute) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = json.readTree(body);
            JsonNode properties = root.path("features").path(0).path("properties");
            if (!properties.isObject()) {
                return null;
            }
            if (attribute != null && !attribute.isBlank()) {
                return finite(properties.get(attribute.trim()));
            }
            Double found = null;
            var fields = properties.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                Double value = finite(field.getValue());
                if (value != null) {
                    found = value;
                    break;
                }
            }
            return found;
        } catch (Exception exception) {
            log.warn("map.elevation.unreadable reason={}", exception.getMessage());
            return null;
        }
    }

    private static Double finite(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            double value = node.doubleValue();
            return Double.isFinite(value) ? value : null;
        }
        if (node.isTextual()) {
            try {
                double value = Double.parseDouble(node.asText().trim());
                return Double.isFinite(value) ? value : null;
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return null;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
