package com.gis.warplan.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.service.geoserver.GeoServerCapabilityCache;
import com.gis.warplan.service.geoserver.GeoServerException;
import com.gis.warplan.service.geoserver.GeoServerRestClient;
import com.gis.warplan.service.geoserver.GeoServerRestClient.Connection;
import com.gis.warplan.service.geoserver.GeoServerServiceAddresses;

/**
 * Copies GeoServer layer details onto a catalog layer.
 * A metadata failure is stored on the layer and does not remove the catalog row.
 */
@Service
public class GeoServerLayerMetadataService {

    private final GeoServerConnectionService connections;
    private final GeoServerRestClient client;
    private final GeoServerCapabilityCache capabilities;
    private final ObjectMapper json;

    public GeoServerLayerMetadataService(GeoServerConnectionService connections, GeoServerRestClient client,
            GeoServerCapabilityCache capabilities, ObjectMapper json) {
        this.connections = connections;
        this.client = client;
        this.capabilities = capabilities;
        this.json = json;
    }

    public void refresh(MapLayer layer, GisServer server) {
        refresh(layer, server, capabilities.snapshot(server));
    }

    public void refresh(MapLayer layer, GisServer server, GeoServerCapabilityCache.Snapshot snapshot) {
        if (layer == null || server == null) {
            return;
        }
        String qualified = layer.getWmsLayers();
        layer.setWorkspace(GeoServerServiceAddresses.workspaceOf(qualified));
        layer.setMetadataRefreshedAt(Instant.now());
        try {
            Connection connection = connections.connectionFor(server);
            Map<String, Object> document = client.layerDocument(connection, qualified);
            applyDocument(layer, document);
            applyCapabilities(layer, qualified, snapshot);
            layer.setMetadataError(null);
        } catch (GeoServerException ex) {
            layer.setMetadataError(trim(ex.getMessage()));
            applyCapabilities(layer, qualified, snapshot);
        } catch (RuntimeException ex) {
            layer.setMetadataError(trim(ex.getMessage()));
        }
    }

    private void applyDocument(MapLayer layer, Map<String, Object> document) {
        String title = string(document.get("title"));
        layer.setGsTitle(blankToNull(title));
        layer.setGsAbstract(blankToNull(string(document.get("abstract"))));
        boolean coverage = Boolean.TRUE.equals(document.get("coverage"));
        String type = string(document.get("type"));
        layer.setLayerKind(coverage || "RASTER".equalsIgnoreCase(type) ? "coverage" : "vector");
        layer.setDefaultStyle(blankToNull(string(document.get("defaultStyle"))));
        layer.setAvailableStyles(write(document.get("styles")));
        layer.setNativeCrs(blankToNull(string(document.get("nativeCrs"))));
        layer.setAttributesJson(write(document.get("attributes")));
        if (document.get("west") instanceof Number west) {
            layer.setWest(west.doubleValue());
            layer.setSouth(number(document.get("south")));
            layer.setEast(number(document.get("east")));
            layer.setNorth(number(document.get("north")));
        }
        Double scaleX = number(document.get("scaleX"));
        if (scaleX != null && scaleX > 0) {
            String crs = layer.getNativeCrs() == null ? "" : layer.getNativeCrs().toUpperCase();
            if (crs.contains("4326") || crs.contains("4269")) {
                layer.setRasterResolutionM(scaleX * 111_320d);
            } else {
                layer.setRasterResolutionM(scaleX);
            }
        }
    }

    private void applyCapabilities(MapLayer layer, String qualified, GeoServerCapabilityCache.Snapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        layer.setWmsAvailable(snapshot.wms() && (snapshot.wmsLayers().isEmpty()
                || capabilities.advertises(snapshot.wmsLayers(), qualified)));
        boolean wmts = snapshot.wmts() && capabilities.advertises(snapshot.wmtsLayers(), qualified);
        layer.setWmtsAvailable(wmts);
        layer.setWfsAvailable(snapshot.wfs() && capabilities.advertises(snapshot.wfsTypes(), qualified));
        String coverageId = qualified.replace(':', '_').replace(":", "_");
        layer.setWcsAvailable(snapshot.wcs() && (capabilities.advertises(snapshot.wcsCoverages(), qualified)
                || snapshot.wcsCoverages().contains(coverageId)
                || snapshot.wcsCoverages().contains(qualified.replace(":", "__"))));
        layer.setQueryable(capabilities.advertises(snapshot.queryableLayers(), qualified)
                || Boolean.TRUE.equals(layer.getWfsAvailable())
                || "coverage".equals(layer.getLayerKind()));
        List<String> matrices = new ArrayList<>();
        for (String matrix : snapshot.wmtsMatrixSets()) {
            if (matrix.equals("EPSG:900913") || matrix.equals("EPSG:3857") || matrix.equals("EPSG:4326")
                    || matrix.startsWith("EPSG:")) {
                matrices.add(matrix);
            }
        }
        layer.setWmtsMatrixSets(write(matrices));
        layer.setWmtsFormats(write(new ArrayList<>(snapshot.wmtsFormats())));
    }

    private String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    private static String trim(String message) {
        if (message == null) {
            return "GeoServer metadata could not be read.";
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
