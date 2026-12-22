package com.gis.warplan.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.GsStyle;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapLayerGroup;
import com.gis.warplan.repository.GsStyleRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.service.geoserver.GeoServerRestClient;
import com.gis.warplan.service.geoserver.GeoServerRestClient.Connection;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;

@Service
public class GeoServerImportService {

    private final MapCatalogService catalog;
    private final MapLayerRepository layers;
    private final MapLayerGroupService groups;
    private final GeoServerConnectionService connections;
    private final GeoServerRestClient client;
    private final GsStyleRepository styles;
    private final AuditService audit;
    private final DomainEventPublisher realtime;
    private final GeoServerLayerMetadataService metadata;
    private final com.gis.warplan.service.geoserver.GeoServerCapabilityCache capabilities;
    private final com.gis.warplan.repository.GisServerRepository servers;

    public GeoServerImportService(MapCatalogService catalog, MapLayerRepository layers, MapLayerGroupService groups,
            GeoServerConnectionService connections, GeoServerRestClient client, GsStyleRepository styles,
            AuditService audit, DomainEventPublisher realtime, GeoServerLayerMetadataService metadata,
            com.gis.warplan.service.geoserver.GeoServerCapabilityCache capabilities,
            com.gis.warplan.repository.GisServerRepository servers) {
        this.catalog = catalog;
        this.layers = layers;
        this.groups = groups;
        this.connections = connections;
        this.client = client;
        this.styles = styles;
        this.audit = audit;
        this.realtime = realtime;
        this.metadata = metadata;
        this.capabilities = capabilities;
        this.servers = servers;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> discover(Long gisServerId) {
        GisServer server = catalog.getServer(gisServerId);
        Connection connection = connections.connectionFor(server);
        Set<String> knownLayers = layers.findByGisServerIdOrderBySortOrderAscIdAsc(gisServerId).stream()
                .map(MapLayer::getWmsLayers).collect(Collectors.toSet());
        Set<String> knownGroups = groups.list().stream()
                .filter(group -> group.getGisServerId().equals(gisServerId))
                .map(group -> group.getGsLayerGroupName() == null ? group.getCode() : group.getGsLayerGroupName())
                .collect(Collectors.toSet());

        List<Map<String, Object>> layerRows = new ArrayList<>();
        for (String name : client.listLayers(connection)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", name);
            row.put("inApp", knownLayers.contains(name));
            layerRows.add(row);
        }
        List<Map<String, Object>> groupRows = new ArrayList<>();
        java.util.LinkedHashSet<String> seenGroups = new java.util.LinkedHashSet<>();
        for (String name : client.listLayerGroups(connection)) {
            addGroupRow(groupRows, seenGroups, knownGroups, name, null);
        }
        for (String workspace : client.listWorkspaces(connection)) {
            for (String name : client.listLayerGroups(connection, workspace)) {
                String qualified = name.contains(":") ? name : workspace + ":" + name;
                addGroupRow(groupRows, seenGroups, knownGroups, qualified, workspace);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("workspaces", client.listWorkspaces(connection));
        result.put("layers", layerRows);
        result.put("layerGroups", groupRows);
        result.put("styles", client.listStyles(connection));
        List<String> stores = new ArrayList<>();
        for (String workspace : client.listWorkspaces(connection)) {
            stores.addAll(client.listDatastores(connection, workspace));
        }
        result.put("stores", stores);
        result.put("appGroups", groups.list().stream()
                .filter(group -> group.getGisServerId().equals(gisServerId))
                .map(group -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", group.getId());
                    row.put("code", group.getCode());
                    row.put("label", group.getLabel());
                    return row;
                }).toList());
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Double> extent(Long gisServerId, String wmsLayers) {
        Map<String, Object> preview = footprintPlaces(gisServerId, wmsLayers);
        Map<String, Double> result = new LinkedHashMap<>();
        result.put("west", (Double) preview.get("west"));
        result.put("south", (Double) preview.get("south"));
        result.put("east", (Double) preview.get("east"));
        result.put("north", (Double) preview.get("north"));
        return result;
    }

    /**
     * Overall extent plus one mark per feature place (or a single centre when the layer has no WFS
     * features, e.g. a raster). Used when enabling a footprint so marks sit where the layer has content.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> footprintPlaces(Long gisServerId, String wmsLayers) {
        if (wmsLayers == null || wmsLayers.isBlank()) {
            throw new BadRequestException("WMS layers name is required.");
        }
        GisServer server = catalog.getServer(gisServerId);
        Connection connection = connections.connectionFor(server);
        String name = wmsLayers.trim();
        // First WMS name when several are comma-separated.
        String typeName = name.contains(",") ? name.substring(0, name.indexOf(',')).trim() : name;
        double[] box = client.latLonBounds(connection, typeName);
        List<GeoServerRestClient.FeaturePlace> sampled = client.featurePlaces(connection, wfsUrl(server), typeName, 500,
                80);
        List<Map<String, Double>> points = new ArrayList<>();
        if (sampled.isEmpty()) {
            Map<String, Double> centre = new LinkedHashMap<>();
            centre.put("lon", (box[0] + box[2]) / 2.0);
            centre.put("lat", (box[1] + box[3]) / 2.0);
            centre.put("west", box[0]);
            centre.put("south", box[1]);
            centre.put("east", box[2]);
            centre.put("north", box[3]);
            points.add(centre);
        } else {
            double west = sampled.get(0).west();
            double south = sampled.get(0).south();
            double east = sampled.get(0).east();
            double north = sampled.get(0).north();
            for (GeoServerRestClient.FeaturePlace place : sampled) {
                Map<String, Double> row = new LinkedHashMap<>();
                row.put("lon", place.lon());
                row.put("lat", place.lat());
                row.put("west", place.west());
                row.put("south", place.south());
                row.put("east", place.east());
                row.put("north", place.north());
                points.add(row);
                west = Math.min(west, place.west());
                south = Math.min(south, place.south());
                east = Math.max(east, place.east());
                north = Math.max(north, place.north());
            }
            box = new double[] { west, south, east, north };
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("west", box[0]);
        result.put("south", box[1]);
        result.put("east", box[2]);
        result.put("north", box[3]);
        result.put("points", points);
        return result;
    }

    private static String wfsUrl(GisServer server) {
        if (server.getWfsUrl() != null && !server.getWfsUrl().isBlank()) {
            return server.getWfsUrl().trim();
        }
        String wms = server.getWmsUrl() == null ? "" : server.getWmsUrl().trim();
        if (wms.isBlank()) {
            return "";
        }
        String lower = wms.toLowerCase(Locale.ROOT);
        int at = lower.lastIndexOf("/wms");
        if (at >= 0) {
            return wms.substring(0, at) + "/wfs" + wms.substring(at + 4);
        }
        if (lower.endsWith("/")) {
            return wms + "wfs";
        }
        return wms + "/wfs";
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getLayerGroup(Long gisServerId, String name) {
        GisServer server = catalog.getServer(gisServerId);
        return client.getLayerGroup(connections.connectionFor(server), server.getWorkspaceDefault(), name);
    }

    @Transactional
    public Map<String, Object> importLayers(Long gisServerId, List<ImportLayer> requests, boolean syncGroupsToGeoServer) {
        if (requests == null || requests.isEmpty()) {
            throw new BadRequestException("Select at least one layer to import.");
        }
        GisServer server = catalog.getServer(gisServerId);
        capabilities.invalidate(gisServerId);
        var snapshot = capabilities.snapshot(server);
        Set<String> usedCodes = layers.findAll().stream().map(MapLayer::getCode).collect(Collectors.toSet());
        boolean largeBatch = requests.size() >= 8;
        catalog.beginCatalogBatch();
        int imported = 0;
        int skipped = 0;
        int refreshed = 0;
        int failed = 0;
        List<Long> ids = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        Map<String, List<Long>> byGroup = new LinkedHashMap<>();
        try {
        for (ImportLayer request : requests) {
            if (request == null || request.wmsLayers() == null || request.wmsLayers().isBlank()) {
                continue;
            }
            String wms = request.wmsLayers().trim();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("wmsLayers", wms);
            try {
            var existing = layers.findByGisServerIdAndWmsLayers(gisServerId, wms);
            MapLayer layer;
            if (existing.isPresent()) {
                skipped++;
                layer = existing.get();
                boolean dirty = false;
                if (request.transparent() != null) {
                    layer.setTransparent(request.transparent());
                    dirty = true;
                }
                if (request.baseLayer() != null) {
                    layer.setBaseLayer(request.baseLayer());
                    dirty = true;
                }
                if (request.defaultVisible() != null) {
                    layer.setDefaultVisible(request.defaultVisible());
                    dirty = true;
                }
                if (request.active() != null) {
                    layer.setActive(request.active());
                    dirty = true;
                }
                metadata.refresh(layer, server, snapshot);
                if (layer.getGsTitle() != null && shortName(wms).equals(layer.getLabel())) {
                    layer.setLabel(trimLabel(layer.getGsTitle()));
                }
                layers.save(layer);
                refreshed++;
                row.put("status", "refreshed");
                if (dirty) {
                    row.put("updatedChoices", true);
                }
            } else {
                String code = blank(request.code(), codeFrom(wms));
                String label = blank(request.label(), shortName(wms));
                boolean transparent = request.transparent() == null || request.transparent();
                boolean baseLayer = Boolean.TRUE.equals(request.baseLayer());
                boolean defaultVisible = request.defaultVisible() != null
                        ? request.defaultVisible()
                        : !largeBatch;
                boolean active = request.active() == null || request.active();
                // groupName is unused — grouping is MapLayerGroup membership only.
                layer = catalog.createLayer(gisServerId, uniqueCode(code, usedCodes), label, null, wms,
                        "image/png", transparent, baseLayer, null, defaultVisible, BigDecimal.ONE, null, null, null,
                        null, active);
                metadata.refresh(layer, server, snapshot);
                if ((request.label() == null || request.label().isBlank()) && layer.getGsTitle() != null) {
                    layer.setLabel(trimLabel(layer.getGsTitle()));
                }
                layers.save(layer);
                imported++;
                row.put("status", "imported");
            }
            ids.add(layer.getId());
            row.put("layerId", layer.getId());
            if (layer.getMetadataError() != null) {
                row.put("metadataError", layer.getMetadataError());
            }
            if (request.groupCode() != null && !request.groupCode().isBlank()) {
                String key = request.groupCode().trim();
                byGroup.computeIfAbsent(key, ignored -> new ArrayList<>()).add(layer.getId());
            }
            } catch (RuntimeException ex) {
                failed++;
                row.put("status", "failed");
                row.put("reason", ex.getMessage());
            }
            results.add(row);
        }
        int grouped = 0;
        List<String> warnings = new ArrayList<>();
        for (Map.Entry<String, List<Long>> entry : byGroup.entrySet()) {
            boolean visible = requests.stream().anyMatch(request -> request != null && request.groupCode() != null
                    && entry.getKey().equalsIgnoreCase(request.groupCode().trim())
                    && (request.defaultVisible() == null || request.defaultVisible()));
            var existingGroup = groups.resolveExisting(gisServerId, entry.getKey(), entry.getKey());
            String note = groups.assignLayers(gisServerId, entry.getKey(), entry.getValue(), syncGroupsToGeoServer);
            if (existingGroup.isEmpty() && visible) {
                groups.resolveExisting(gisServerId, entry.getKey(), entry.getKey())
                        .ifPresent(group -> groups.applyImportDefaults(group.getId(), null, null, true, null));
            }
            if (note != null && !note.isBlank()) {
                warnings.add(note);
            }
            grouped++;
        }
        audit.record("IMPORT", "MapLayer", null,
                "Imported " + imported + " layers (" + skipped + " skipped, " + grouped + " groups)", Map.of());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("imported", imported);
        result.put("skipped", skipped);
        result.put("refreshed", refreshed);
        result.put("failed", failed);
        result.put("groupsUpdated", grouped);
        result.put("layerIds", ids);
        result.put("results", results);
        result.put("warnings", warnings);
        return result;
        } finally {
            catalog.endCatalogBatch("GeoServer layers were imported.");
        }
    }

    @Transactional
    public Map<String, Object> importLayerGroups(Long gisServerId, List<ImportGroup> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BadRequestException("Select at least one layer group to import.");
        }
        GisServer server = catalog.getServer(gisServerId);
        Connection connection = connections.connectionFor(server);
        capabilities.invalidate(gisServerId);
        catalog.beginCatalogBatch();
        int imported = 0;
        int refreshed = 0;
        List<Long> ids = new ArrayList<>();
        try {
        for (ImportGroup request : requests) {
            if (request == null || request.gsName() == null || request.gsName().isBlank()) {
                continue;
            }
            String gsName = request.gsName().trim();
            String shortName = gsName.contains(":") ? gsName.substring(gsName.indexOf(':') + 1) : gsName;
            String preferredLabel = blank(request.label(), shortName);
            String codeHint = blank(request.code(), codeFrom(shortName));
            boolean transparent = request.transparent() == null || request.transparent();
            boolean baseLayer = Boolean.TRUE.equals(request.baseLayer());
            boolean defaultVisible = request.defaultVisible() == null || request.defaultVisible();
            boolean active = request.active() == null || request.active();
            List<Long> memberIds = hydrateGroupMembers(server, connection, gisServerId, shortName, preferredLabel,
                    transparent, defaultVisible, active);
            var existing = groups.resolveExisting(gisServerId, codeHint, preferredLabel);
            // Copy the GeoServer group's members into a Warplan group. Do not create or update a GeoServer group.
            MapLayerGroup group = groups.upsertFromPublish(gisServerId, codeHint, preferredLabel, null, memberIds,
                    false);
            groups.applyImportDefaults(group.getId(), transparent, active, defaultVisible, baseLayer);
            if (existing.isPresent()) {
                refreshed++;
            } else {
                imported++;
            }
            ids.add(group.getId());
        }
        audit.record("IMPORT", "MapLayerGroup", null,
                "Imported " + imported + " layer groups (" + refreshed + " refreshed)", Map.of());
        return Map.of("imported", imported, "refreshed", refreshed, "groupIds", ids);
        } finally {
            catalog.endCatalogBatch("GeoServer layer groups were imported.");
        }
    }

    private List<Long> hydrateGroupMembers(GisServer server, Connection connection, Long gisServerId, String shortName,
            String preferredLabel, boolean transparent, boolean defaultVisible, boolean active) {
        List<Long> memberIds = new ArrayList<>();
        collectLeafMembers(server, connection, gisServerId, shortName, preferredLabel, transparent, defaultVisible,
                active, memberIds, new java.util.HashSet<>(), 0);
        // GeoServer group with no listed publishables: still expose the group WMS as one catalog layer.
        if (memberIds.isEmpty()) {
            String wms = qualify(server, connection, shortName, null);
            MapLayer layer = layers.findByGisServerIdAndWmsLayers(gisServerId, wms).orElseGet(() -> catalog.createLayer(
                    gisServerId, uniqueCode(codeFrom(wms)), shortName(wms), null, wms, "image/png", transparent,
                    false, null, defaultVisible, BigDecimal.ONE, null, null, null, null, active));
            memberIds.add(layer.getId());
        }
        return memberIds;
    }

    /**
     * Flatten GeoServer publishables into catalog layers. Nested {@code layerGroup} entries are expanded
     * so Map Filters can list real leaf layers.
     */
    private void collectLeafMembers(GisServer server, Connection connection, Long gisServerId, String shortName,
            String preferredLabel, boolean transparent, boolean defaultVisible, boolean active, List<Long> memberIds,
            Set<String> visiting, int depth) {
        if (depth > 6 || shortName == null || shortName.isBlank()) {
            return;
        }
        String key = shortName.toLowerCase(Locale.ROOT);
        if (!visiting.add(key)) {
            return;
        }
        String groupWorkspace = server.getWorkspaceDefault();
        Map<String, Object> detail;
        try {
            detail = client.getLayerGroup(connection, groupWorkspace, shortName);
        } catch (RuntimeException first) {
            detail = null;
            for (String workspace : client.listWorkspaces(connection)) {
                try {
                    detail = client.getLayerGroup(connection, workspace, shortName);
                    groupWorkspace = workspace;
                    break;
                } catch (RuntimeException ignored) {
                    // Try the next workspace. A global group is loaded below.
                }
            }
            if (detail == null) {
                detail = client.getLayerGroup(connection, null, shortName);
            }
        }
        String title = detail.get("title") instanceof String titleValue && !titleValue.isBlank()
                ? titleValue
                : preferredLabel;
        @SuppressWarnings("unchecked")
        List<Map<String, String>> publishables = (List<Map<String, String>>) detail.getOrDefault("publishables",
                List.of());
        if (publishables.isEmpty()) {
            @SuppressWarnings("unchecked")
            List<String> names = (List<String>) detail.getOrDefault("layers", List.of());
            for (String name : names) {
                addLeafLayer(server, connection, gisServerId, name, groupWorkspace, title, transparent, defaultVisible,
                        active, memberIds);
            }
            visiting.remove(key);
            return;
        }
        for (Map<String, String> published : publishables) {
            if (published == null) {
                continue;
            }
            String name = published.get("name");
            String type = published.getOrDefault("type", "layer");
            if (name == null || name.isBlank()) {
                continue;
            }
            if (type.toLowerCase(Locale.ROOT).contains("group")) {
                String nestedShort = name.contains(":") ? name.substring(name.indexOf(':') + 1) : name;
                collectLeafMembers(server, connection, gisServerId, nestedShort, nestedShort, transparent,
                        defaultVisible, active, memberIds, visiting, depth + 1);
            } else {
                addLeafLayer(server, connection, gisServerId, name, groupWorkspace, title, transparent, defaultVisible,
                        active, memberIds);
            }
        }
        visiting.remove(key);
    }

    private void addLeafLayer(GisServer server, Connection connection, Long gisServerId, String memberName,
            String groupWorkspace, String groupLabel, boolean transparent, boolean defaultVisible, boolean active,
            List<Long> memberIds) {
        if (memberName == null || memberName.isBlank()) {
            return;
        }
        String wms = qualify(server, connection, memberName, groupWorkspace);
        MapLayer layer = layers.findByGisServerIdAndWmsLayers(gisServerId, wms).orElseGet(() -> catalog.createLayer(
                gisServerId, uniqueCode(codeFrom(wms)), shortName(wms), null, wms, "image/png", transparent, false,
                null, defaultVisible, BigDecimal.ONE, null, null, null, null, active));
        metadata.refresh(layer, server);
        if (layer.getGsTitle() != null && shortName(wms).equals(layer.getLabel())) {
            layer.setLabel(trimLabel(layer.getGsTitle()));
        }
        layers.save(layer);
        if (!layer.isActive()) {
            layer.setActive(true);
            layers.save(layer);
        }
        if (!memberIds.contains(layer.getId())) {
            memberIds.add(layer.getId());
        }
    }

    private String qualify(GisServer server, Connection connection, String name, String groupWorkspace) {
        if (name == null || name.isBlank()) {
            return name;
        }
        if (name.contains(":")) {
            return name;
        }
        List<String> matches = new ArrayList<>();
        if (groupWorkspace != null && !groupWorkspace.isBlank()
                && client.layerExists(connection, groupWorkspace + ":" + name)) {
            return groupWorkspace + ":" + name;
        }
        for (String workspace : client.listWorkspaces(connection)) {
            if (client.layerExists(connection, workspace + ":" + name)) {
                matches.add(workspace + ":" + name);
            }
        }
        if (matches.size() == 1) {
            return matches.get(0);
        }
        throw new BadRequestException(matches.isEmpty()
                ? "GeoServer layer " + name + " has no workspace."
                : "GeoServer layer " + name + " exists in more than one workspace.");
    }

    private static void addGroupRow(List<Map<String, Object>> rows, java.util.Set<String> seen, Set<String> known,
            String name, String workspace) {
        if (name == null || name.isBlank() || !seen.add(name)) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", name);
        row.put("qualifiedName", name);
        row.put("workspace", workspace);
        row.put("inApp", known.contains(name));
        rows.add(row);
    }

    private String uniqueCode(String base, Set<String> used) {
        String code = base;
        int i = 2;
        while (used.contains(code) || layers.findByCode(code).isPresent()) {
            code = base + "-" + i++;
        }
        used.add(code);
        return code;
    }

    private static String trimLabel(String title) {
        String value = title.trim();
        return value.length() > 120 ? value.substring(0, 120) : value;
    }

    @Transactional
    public GsStyle uploadStyle(Long gisServerId, String name, String workspace, String sldXml) {
        if (name == null || name.isBlank()) {
            throw new BadRequestException("Style name is required.");
        }
        if (sldXml == null || sldXml.isBlank()) {
            throw new BadRequestException("SLD content is required.");
        }
        GisServer server = catalog.getServer(gisServerId);
        String ws = blank(workspace, server.getWorkspaceDefault(), "ne");
        client.putStyleSld(connections.connectionFor(server), ws, name.trim(), sldXml);
        GsStyle style = styles.findByGisServerIdAndName(gisServerId, name.trim()).orElseGet(GsStyle::new);
        style.setGisServerId(gisServerId);
        style.setName(name.trim());
        style.setWorkspace(ws);
        GsStyle saved = styles.save(style);
        realtime.emit(RealtimeEventTypes.MAP_CATALOG_CHANGED, "GsStyle", saved.getId(), null, null, null,
                "A GeoServer style was uploaded.", Map.of(), Audience.map());
        return saved;
    }

    @Transactional(readOnly = true)
    public List<GsStyle> listStyles(Long gisServerId) {
        return styles.findByGisServerIdOrderByNameAsc(gisServerId);
    }

    private String uniqueCode(String base) {
        String code = base;
        int i = 2;
        while (layers.findByCode(code).isPresent()) {
            code = base + "-" + i++;
        }
        return code;
    }

    private static String codeFrom(String wms) {
        String shortName = shortName(wms).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]+", "-");
        return shortName.isBlank() ? "layer" : shortName;
    }

    private static String shortName(String wms) {
        if (wms == null) {
            return "layer";
        }
        int idx = wms.indexOf(':');
        return idx >= 0 ? wms.substring(idx + 1) : wms;
    }

    private static String blank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    public record ImportLayer(String wmsLayers, String code, String label, String groupCode, Boolean transparent,
            Boolean active, Boolean defaultVisible, Boolean baseLayer) {
    }

    public record ImportGroup(String gsName, String code, String label, Boolean transparent, Boolean active,
            Boolean defaultVisible, Boolean baseLayer) {
    }
}
