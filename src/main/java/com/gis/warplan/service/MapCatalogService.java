package com.gis.warplan.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapLayerGroup;
import com.gis.warplan.domain.MapLayerGroupMember;
import com.gis.warplan.domain.MapViewDefaults;
import com.gis.warplan.repository.GisServerRepository;
import com.gis.warplan.repository.MapLayerGroupMemberRepository;
import com.gis.warplan.repository.MapLayerGroupRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.repository.MapViewDefaultsRepository;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.NotFoundException;

@Service
public class MapCatalogService {

    /** Gap between neighbours so one item can be slotted between two others without renumbering. */
    public static final int ORDER_STEP = 10;

    private static final TypeReference<List<Map<String, Double>>> POINTS_TYPE = new TypeReference<>() {
    };

    private final GisServerRepository servers;
    private final MapLayerRepository layers;
    private final MapViewDefaultsRepository views;
    private final AuditService audit;
    private final SecretCryptoService crypto;
    private final MapLayerGroupRepository layerGroups;
    private final MapLayerGroupMemberRepository groupMembers;
    private final ObjectMapper json;
    private final DomainEventPublisher realtime;
    private final com.gis.warplan.repository.SideRepository sides;
    private final ThreadLocal<Integer> catalogBatch = ThreadLocal.withInitial(() -> 0);

    public MapCatalogService(GisServerRepository servers, MapLayerRepository layers, MapViewDefaultsRepository views,
            AuditService audit, SecretCryptoService crypto, MapLayerGroupRepository layerGroups,
            MapLayerGroupMemberRepository groupMembers, ObjectMapper json, DomainEventPublisher realtime,
            com.gis.warplan.repository.SideRepository sides) {
        this.servers = servers;
        this.layers = layers;
        this.views = views;
        this.audit = audit;
        this.crypto = crypto;
        this.layerGroups = layerGroups;
        this.groupMembers = groupMembers;
        this.json = json;
        this.realtime = realtime;
        this.sides = sides;
    }

    public boolean catalogBatchOpen() {
        return catalogBatch.get() > 0;
    }

    public void beginCatalogBatch() {
        catalogBatch.set(catalogBatch.get() + 1);
    }

    public void endCatalogBatch(String message) {
        int depth = catalogBatch.get() - 1;
        if (depth <= 0) {
            catalogBatch.remove();
            notifyMap("MapLayer", null, message);
        } else {
            catalogBatch.set(depth);
        }
    }

    private void notifyMap(String entityKind, Long id, String message) {
        if (catalogBatch.get() > 0) {
            return;
        }
        realtime.emit(RealtimeEventTypes.MAP_CATALOG_CHANGED, entityKind, id, null, null, null, message, Map.of(),
                Audience.map());
    }

    @Transactional(readOnly = true)
    public MapConfigSnapshot config() {
        return config(null);
    }

    @Transactional(readOnly = true)
    public MapConfigSnapshot config(Long sideId) {
        GisServer server = servers.findFirstByDefaultServerTrueAndEnabledTrueOrderByIdAsc()
                .or(() -> servers.findFirstByEnabledTrueOrderByIdAsc())
                .orElse(null);
        MapViewDefaults view = views.findFirstByOrderByIdAsc().orElseGet(MapCatalogService::blankViewDefaults);
        List<MapLayer> active = layers.findByActiveTrueOrderBySortOrderAscIdAsc();
        Map<Long, MapLayer> byId = new LinkedHashMap<>();
        for (MapLayer layer : active) {
            byId.put(layer.getId(), layer);
        }
        List<MapLayerGroup> groupRows = layerGroups.findByActiveTrueOrderBySortOrderAscIdAsc();
        List<Long> groupIds = groupRows.stream().map(MapLayerGroup::getId).toList();
        List<MapLayerGroupMember> memberRows = groupIds.isEmpty() ? List.of()
                : groupMembers.findByGroupIdInOrderBySortOrderAscIdAsc(groupIds);
        Set<Long> missing = new HashSet<>();
        for (MapLayerGroupMember member : memberRows) {
            if (!byId.containsKey(member.getMapLayerId())) {
                missing.add(member.getMapLayerId());
            }
        }
        if (!missing.isEmpty()) {
            for (MapLayer layer : layers.findAllById(missing)) {
                byId.put(layer.getId(), layer);
            }
        }
        Map<Long, List<MapLayerGroupMember>> membersByGroup = new LinkedHashMap<>();
        for (MapLayerGroupMember member : memberRows) {
            membersByGroup.computeIfAbsent(member.getGroupId(), key -> new ArrayList<>()).add(member);
        }
        List<GroupConfig> groups = groupRows.stream().map(group -> {
            List<GroupMemberConfig> members = membersByGroup.getOrDefault(group.getId(), List.of()).stream()
                    .map(member -> {
                        MapLayer layer = byId.get(member.getMapLayerId());
                        if (layer == null || !layer.isActive()) {
                            return null;
                        }
                        return toMemberConfig(layer, member);
                    }).filter(Objects::nonNull).toList();
            String wms = members.stream().map(GroupMemberConfig::wmsLayers).filter(name -> name != null && !name.isBlank())
                    .reduce((a, b) -> a + "," + b).orElse("");
            return new GroupConfig(group.getId(), group.getCode(), group.getLabel(), wms, group.getSortOrder(),
                    group.isDefaultVisible(), group.isTransparent(), group.isBaseLayer(), group.getSideIds(), members);
        }).toList();
        return filterBySide(new MapConfigSnapshot(server, active, view, groups), sideId);
    }

    public String configETag(MapConfigSnapshot snapshot) {
        Instant latest = Instant.EPOCH;
        if (snapshot.server() != null && snapshot.server().getUpdatedAt() != null) {
            latest = snapshot.server().getUpdatedAt();
        }
        if (snapshot.view() != null && snapshot.view().getUpdatedAt() != null
                && snapshot.view().getUpdatedAt().isAfter(latest)) {
            latest = snapshot.view().getUpdatedAt();
        }
        int layers = snapshot.layers() == null ? 0 : snapshot.layers().size();
        int groups = snapshot.groups() == null ? 0 : snapshot.groups().size();
        for (MapLayer layer : snapshot.layers() == null ? List.<MapLayer>of() : snapshot.layers()) {
            if (layer.getUpdatedAt() != null && layer.getUpdatedAt().isAfter(latest)) {
                latest = layer.getUpdatedAt();
            }
        }
        if (snapshot.groups() != null) {
            for (GroupConfig group : snapshot.groups()) {
                MapLayerGroup stored = layerGroups.findById(group.id()).orElse(null);
                if (stored != null && stored.getUpdatedAt() != null && stored.getUpdatedAt().isAfter(latest)) {
                    latest = stored.getUpdatedAt();
                }
            }
        }
        return latest.toEpochMilli() + "-" + layers + "-" + groups;
    }

    private GroupMemberConfig toMemberConfig(MapLayer layer, MapLayerGroupMember member) {
        return new GroupMemberConfig(layer.getId(), layer.getCode(), layer.getLabel(), layer.getWmsLayers(),
                member.getSortOrder(), member.getStyleName(), layer.isDefaultVisible(), layer.getDefaultOpacity(),
                layer.isTransparent(), layer.isBaseLayer(), layer.getMinZoom(), layer.getMaxZoom(),
                layer.getCqlFilter(), layer.getViewParams(), layer.getSideIds(), layer.isFootprintEnabled(),
                layer.getFootprintMinZoom(), layer.getFootprintMaxZoom(), layer.getFootprintIcon(), readPoints(layer));
    }

    private MapConfigSnapshot filterBySide(MapConfigSnapshot snapshot, Long sideId) {
        if (sideId == null) {
            return snapshot;
        }
        List<MapLayer> visibleLayers = snapshot.layers().stream()
                .filter(layer -> allowedForSide(layer.getSideIds(), sideId)).toList();
        List<GroupConfig> visibleGroups = snapshot.groups().stream()
                .filter(group -> allowedForSide(group.sideIds(), sideId))
                .map(group -> new GroupConfig(group.id(), group.code(), group.label(), group.wmsLayers(),
                        group.sortOrder(), group.defaultVisible(), group.transparent(), group.baseLayer(),
                        group.sideIds(),
                        group.members().stream().filter(member -> allowedForSide(member.sideIds(), sideId)).toList()))
                .toList();
        return new MapConfigSnapshot(snapshot.server(), visibleLayers, snapshot.view(), visibleGroups);
    }

    static boolean allowedForSide(String sideIds, Long sideId) {
        if (sideIds == null || sideIds.isBlank() || sideId == null) {
            return true;
        }
        String wanted = String.valueOf(sideId);
        for (String part : sideIds.split("[,;\\s]+")) {
            if (wanted.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public List<GisServer> listServers() {
        return servers.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public GisServer getServer(Long id) {
        return servers.findById(id).orElseThrow(() -> new NotFoundException("GIS server not found."));
    }

    @Transactional
    public GisServer createServer(String code, String name, String wmsUrl, String wmtsUrl, String wfsUrl, String restUrl,
            String workspaceDefault, Boolean enabled, Boolean defaultServer, String restUsername, String restPassword) {
        String trimmedCode = requireCode(code);
        if (servers.findByCode(trimmedCode).isPresent()) {
            throw new ConflictException("A GIS server with this code already exists.");
        }
        GisServer server = new GisServer();
        applyServer(server, trimmedCode, name, wmsUrl, wmtsUrl, wfsUrl, restUrl, workspaceDefault, enabled, defaultServer,
                restUsername, restPassword);
        GisServer saved = servers.save(server);
        audit.record("CREATE", "GisServer", saved.getId(), "GIS server " + saved.getCode() + " created", Map.of());
        notifyMap("GisServer", saved.getId(), "A map server was created.");
        return saved;
    }

    @Transactional
    public GisServer updateServer(Long id, String code, String name, String wmsUrl, String wmtsUrl, String wfsUrl, String restUrl,
            String workspaceDefault, Boolean enabled, Boolean defaultServer, String restUsername, String restPassword) {
        GisServer server = getServer(id);
        String trimmedCode = requireCode(code);
        servers.findByCode(trimmedCode).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw new ConflictException("A GIS server with this code already exists.");
        });
        applyServer(server, trimmedCode, name, wmsUrl, wmtsUrl, wfsUrl, restUrl, workspaceDefault, enabled, defaultServer,
                restUsername, restPassword);
        GisServer saved = servers.save(server);
        audit.record("UPDATE", "GisServer", saved.getId(), "GIS server " + saved.getCode() + " updated", Map.of());
        notifyMap("GisServer", saved.getId(), "A map server was updated.");
        return saved;
    }

    @Transactional
    public void deleteServer(Long id) {
        GisServer server = getServer(id);
        if (layers.countByGisServerId(id) > 0) {
            throw new ConflictException("Remove or reassign map layers before deleting this GIS server.");
        }
        if (layerGroups.countByGisServerId(id) > 0) {
            throw new ConflictException("Remove layer groups before deleting this GIS server.");
        }
        servers.delete(server);
        audit.record("DELETE", "GisServer", id, "GIS server " + server.getCode() + " deleted", Map.of());
        notifyMap("GisServer", id, "A map server was deleted.");
    }

    @Transactional(readOnly = true)
    public List<MapLayer> listLayers() {
        return layers.findAllByOrderBySortOrderAscIdAsc();
    }

    @Transactional(readOnly = true)
    public GisServer findServer(Long id) {
        if (id == null) {
            return null;
        }
        return servers.findById(id).orElse(null);
    }

    @Transactional(readOnly = true)
    public MapLayer getLayer(Long id) {
        return layers.findById(id).orElseThrow(() -> new NotFoundException("Map layer not found."));
    }

    @Transactional(readOnly = true)
    public java.util.Optional<MapLayer> findByServerAndWms(Long gisServerId, String wmsLayers) {
        return layers.findByGisServerIdAndWmsLayers(gisServerId, wmsLayers);
    }

    @Transactional
    public MapLayer createLayer(Long gisServerId, String code, String label, String groupName, String wmsLayers,
            String format, Boolean transparent, Boolean baseLayer, Integer sortOrder, Boolean defaultVisible,
            BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter, String attribution,
            Boolean active) {
        return createLayer(gisServerId, code, label, groupName, wmsLayers, format, transparent, baseLayer, sortOrder,
                defaultVisible, defaultOpacity, minZoom, maxZoom, cqlFilter, attribution, active, null, null);
    }

    @Transactional
    public MapLayer createLayer(Long gisServerId, String code, String label, String groupName, String wmsLayers,
            String format, Boolean transparent, Boolean baseLayer, Integer sortOrder, Boolean defaultVisible,
            BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter, String attribution,
            Boolean active, String sideIds, String viewParams) {
        requireServer(gisServerId);
        String trimmedCode = requireCode(code);
        if (layers.findByCode(trimmedCode).isPresent()) {
            throw new ConflictException("A map layer with this code already exists.");
        }
        MapLayer layer = new MapLayer();
        applyLayer(layer, gisServerId, trimmedCode, label, groupName, wmsLayers, format, transparent, baseLayer,
                sortOrder == null ? nextLayerOrder() : sortOrder, defaultVisible, defaultOpacity, minZoom, maxZoom,
                cqlFilter, attribution, active, sideIds, viewParams);
        MapLayer saved = layers.save(layer);
        audit.record("CREATE", "MapLayer", saved.getId(), "Map layer " + saved.getCode() + " created", Map.of());
        notifyMap("MapLayer", saved.getId(), "A map layer was created.");
        return saved;
    }

    /** A new layer draws above every layer that already exists. */
    @Transactional(readOnly = true)
    public int nextLayerOrder() {
        return layers.maxSortOrder() + ORDER_STEP;
    }

    @Transactional
    public MapLayer updateLayer(Long id, Long gisServerId, String code, String label, String groupName,
            String wmsLayers, String format, Boolean transparent, Boolean baseLayer, Integer sortOrder,
            Boolean defaultVisible, BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter,
            String attribution, Boolean active) {
        return updateLayer(id, gisServerId, code, label, groupName, wmsLayers, format, transparent, baseLayer, sortOrder,
                defaultVisible, defaultOpacity, minZoom, maxZoom, cqlFilter, attribution, active, null, null);
    }

    @Transactional
    public MapLayer updateLayer(Long id, Long gisServerId, String code, String label, String groupName,
            String wmsLayers, String format, Boolean transparent, Boolean baseLayer, Integer sortOrder,
            Boolean defaultVisible, BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter,
            String attribution, Boolean active, String sideIds, String viewParams) {
        MapLayer layer = getLayer(id);
        requireServer(gisServerId);
        String trimmedCode = requireCode(code);
        layers.findByCode(trimmedCode).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw new ConflictException("A map layer with this code already exists.");
        });
        applyLayer(layer, gisServerId, trimmedCode, label, groupName, wmsLayers, format, transparent, baseLayer,
                sortOrder == null ? layer.getSortOrder() : sortOrder, defaultVisible, defaultOpacity, minZoom, maxZoom,
                cqlFilter, attribution, active, sideIds, viewParams);
        MapLayer saved = layers.save(layer);
        audit.record("UPDATE", "MapLayer", saved.getId(), "Map layer " + saved.getCode() + " updated", Map.of());
        notifyMap("MapLayer", saved.getId(), "A map layer was updated.");
        return saved;
    }

    @Transactional
    public void deleteLayer(Long id) {
        MapLayer layer = getLayer(id);
        groupMembers.deleteByMapLayerId(id);
        layers.delete(layer);
        audit.record("DELETE", "MapLayer", id, "Map layer " + layer.getCode() + " deleted", Map.of());
        notifyMap("MapLayer", id, "A map layer was deleted.");
    }

    /**
     * Patch only shared display/catalog fields across many layers.
     * Identity fields (code, label, wmsLayers, gisServerId) are never changed here.
     * Null patch values mean “leave unchanged”; {@code clearGroupName} clears the group.
     */
    @Transactional
    public int bulkUpdateLayers(List<Long> ids, Boolean transparent, Boolean baseLayer, Boolean defaultVisible,
            Boolean active, Boolean setGroupName, String groupName) {
        if (ids == null || ids.isEmpty()) {
            throw new BadRequestException("Select at least one layer.");
        }
        boolean any = transparent != null || baseLayer != null || defaultVisible != null || active != null
                || Boolean.TRUE.equals(setGroupName);
        if (!any) {
            throw new BadRequestException("Choose at least one property to change.");
        }
        int updated = 0;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            MapLayer layer = layers.findById(id).orElse(null);
            if (layer == null) {
                continue;
            }
            if (transparent != null) {
                layer.setTransparent(transparent);
            }
            if (baseLayer != null) {
                layer.setBaseLayer(baseLayer);
            }
            if (defaultVisible != null) {
                layer.setDefaultVisible(defaultVisible);
            }
            if (active != null) {
                layer.setActive(active);
            }
            if (Boolean.TRUE.equals(setGroupName)) {
                layer.setGroupName(blankToNull(groupName));
            }
            layers.save(layer);
            updated++;
        }
        audit.record("UPDATE", "MapLayer", null, "Bulk updated " + updated + " map layer(s)", Map.of("count", updated));
        notifyMap("MapLayer", null, "Map layers were updated.");
        return updated;
    }

    @Transactional
    public int bulkDeleteLayers(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BadRequestException("Select at least one layer.");
        }
        int deleted = 0;
        for (Long id : ids) {
            if (id == null || !layers.existsById(id)) {
                continue;
            }
            groupMembers.deleteByMapLayerId(id);
            layers.deleteById(id);
            deleted++;
        }
        audit.record("DELETE", "MapLayer", null, "Bulk deleted " + deleted + " map layer(s)", Map.of("count", deleted));
        notifyMap("MapLayer", null, "Map layers were deleted.");
        return deleted;
    }

    /**
     * Save the order shown in Map Layers. Each list is top-first: the first id draws on top.
     * Unknown ids are skipped.
     */
    @Transactional
    public void saveDrawOrder(List<Long> groupIdsTopFirst, List<Long> layerIdsTopFirst) {
        if (groupIdsTopFirst != null && !groupIdsTopFirst.isEmpty()) {
            List<MapLayerGroup> ordered = groupIdsTopFirst.stream().distinct()
                    .map(id -> id == null ? null : layerGroups.findById(id).orElse(null))
                    .filter(java.util.Objects::nonNull).toList();
            layerGroups.saveAll(renumberTopFirst(ordered, MapLayerGroup::getSortOrder, MapLayerGroup::setSortOrder));
        }
        if (layerIdsTopFirst != null && !layerIdsTopFirst.isEmpty()) {
            List<MapLayer> ordered = layerIdsTopFirst.stream().distinct()
                    .map(id -> id == null ? null : layers.findById(id).orElse(null))
                    .filter(java.util.Objects::nonNull).toList();
            layers.saveAll(renumberTopFirst(ordered, MapLayer::getSortOrder, MapLayer::setSortOrder));
        }
        audit.record("UPDATE", "MapLayer", null, "Map draw order changed", Map.of());
        notifyMap("MapLayer", null, "Map draw order changed.");
    }

    /**
     * Older catalogs gave everything the same order (100), so the map drew ties in no fixed order.
     * Where a list has ties, renumber it in the order Map Layers shows it. Lists without ties are left alone.
     */
    @Transactional
    public int normalizeDrawOrder() {
        int changed = 0;
        List<MapLayerGroup> allGroups = layerGroups.findAll();
        if (hasTies(allGroups, MapLayerGroup::getSortOrder)) {
            List<MapLayerGroup> ordered = allGroups.stream().sorted(java.util.Comparator
                    .comparing(MapLayerGroup::isBaseLayer)
                    .thenComparing(MapLayerGroup::getSortOrder, java.util.Comparator.reverseOrder())
                    .thenComparing(group -> String.valueOf(group.getLabel()), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(MapLayerGroup::getId)).toList();
            List<MapLayerGroup> touched = renumberTopFirst(ordered, MapLayerGroup::getSortOrder,
                    MapLayerGroup::setSortOrder);
            layerGroups.saveAll(touched);
            changed += touched.size();
        }
        List<MapLayer> allLayers = layers.findAll();
        java.util.Comparator<MapLayer> layerOrder = java.util.Comparator
                .comparing(MapLayer::isBaseLayer)
                .thenComparing(MapLayer::getSortOrder, java.util.Comparator.reverseOrder())
                .thenComparing(layer -> String.valueOf(layer.getLabel()), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(MapLayer::getId);
        if (hasTies(allLayers, MapLayer::getSortOrder)) {
            List<MapLayer> touched = renumberTopFirst(allLayers.stream().sorted(layerOrder).toList(),
                    MapLayer::getSortOrder, MapLayer::setSortOrder);
            layers.saveAll(touched);
            changed += touched.size();
        }
        Map<Long, MapLayer> layerById = new java.util.HashMap<>();
        allLayers.forEach(layer -> layerById.put(layer.getId(), layer));
        for (MapLayerGroup group : allGroups) {
            List<MapLayerGroupMember> rows = groupMembers
                    .findByGroupIdOrderBySortOrderAscIdAsc(group.getId());
            if (!hasTies(rows, MapLayerGroupMember::getSortOrder)) {
                continue;
            }
            List<MapLayerGroupMember> ordered = rows.stream().sorted(java.util.Comparator
                    .comparing((MapLayerGroupMember member) -> {
                        MapLayer layer = layerById.get(member.getMapLayerId());
                        return layer != null && layer.isBaseLayer();
                    })
                    .thenComparing(MapLayerGroupMember::getSortOrder,
                            java.util.Comparator.reverseOrder())
                    .thenComparing(member -> {
                        MapLayer layer = layerById.get(member.getMapLayerId());
                        return layer == null ? "" : String.valueOf(layer.getLabel());
                    }, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(MapLayerGroupMember::getId)).toList();
            List<MapLayerGroupMember> touched = renumberTopFirst(ordered,
                    MapLayerGroupMember::getSortOrder,
                    MapLayerGroupMember::setSortOrder);
            groupMembers.saveAll(touched);
            changed += touched.size();
        }
        return changed;
    }

    /** Top item gets the highest number. Returns only the items whose number changed. */
    public static <T> List<T> renumberTopFirst(List<T> topFirst, java.util.function.ToIntFunction<T> getter,
            java.util.function.ObjIntConsumer<T> setter) {
        List<T> touched = new java.util.ArrayList<>();
        int order = topFirst.size() * ORDER_STEP;
        for (T item : topFirst) {
            if (getter.applyAsInt(item) != order) {
                setter.accept(item, order);
                touched.add(item);
            }
            order -= ORDER_STEP;
        }
        return touched;
    }

    private static <T> boolean hasTies(List<T> items, java.util.function.ToIntFunction<T> getter) {
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (T item : items) {
            if (!seen.add(getter.applyAsInt(item))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns stored home-view settings, or an unsaved blank default when the catalog
     * has not been configured yet (fresh install — no map seed).
     */
    @Transactional(readOnly = true)
    public MapViewDefaults getViewDefaults() {
        return views.findFirstByOrderByIdAsc().orElseGet(MapCatalogService::blankViewDefaults);
    }

    /** In-memory defaults only — not persisted until an administrator saves view defaults. */
    public static MapViewDefaults blankViewDefaults() {
        MapViewDefaults view = new MapViewDefaults();
        view.setBasemapSource("wms");
        view.setCenterLon(0);
        view.setCenterLat(0);
        view.setZoom(2);
        view.setMinZoom(0);
        view.setMaxZoom(19);
        view.setDataCrs("EPSG:4326");
        view.setViewCrs("EPSG:3857");
        view.setElevationPositiveUp(true);
        return view;
    }

    @Transactional
    public MapViewDefaults updateViewDefaults(Double centerLon, Double centerLat, Integer zoom, Integer minZoom,
            Integer maxZoom, Long defaultGisServerId, String dataCrs, String viewCrs, Long elevationLayerId,
            String elevationAttribute, Boolean elevationPositiveUp) {
        MapViewDefaults view = views.findFirstByOrderByIdAsc().orElseGet(MapViewDefaults::new);
        if (defaultGisServerId != null) {
            requireServer(defaultGisServerId);
        }
        if (elevationLayerId != null) {
            getLayer(elevationLayerId);
        }
        view.setBasemapSource("wms");
        view.setCenterLon(centerLon == null ? view.getCenterLon() : centerLon);
        view.setCenterLat(centerLat == null ? view.getCenterLat() : centerLat);
        view.setZoom(zoom == null ? (view.getId() == null ? 5 : view.getZoom()) : zoom);
        view.setMinZoom(minZoom == null ? (view.getId() == null ? 3 : view.getMinZoom()) : minZoom);
        view.setMaxZoom(maxZoom == null ? (view.getId() == null ? 12 : view.getMaxZoom()) : maxZoom);
        view.setDefaultGisServerId(defaultGisServerId);
        view.setDataCrs(normalizeCrs(dataCrs, view.getDataCrs(), "EPSG:4326"));
        view.setViewCrs(normalizeCrs(viewCrs, view.getViewCrs(), "EPSG:3857"));
        view.setElevationLayerId(elevationLayerId);
        view.setElevationAttribute(blankToNull(elevationAttribute));
        if (elevationPositiveUp != null) {
            view.setElevationPositiveUp(elevationPositiveUp);
        }
        if (view.getId() == null && (centerLon == null || centerLat == null)) {
            throw new BadRequestException("Center longitude and latitude are required.");
        }
        MapViewDefaults saved = views.save(view);
        audit.record("UPDATE", "MapViewDefaults", saved.getId(), "Map view defaults updated", Map.of());
        notifyMap("MapViewDefaults", saved.getId(), "Map view defaults were updated.");
        return saved;
    }

    private void applyServer(GisServer server, String code, String name, String wmsUrl, String wmtsUrl, String wfsUrl, String restUrl,
            String workspaceDefault, Boolean enabled, Boolean defaultServer, String restUsername, String restPassword) {
        if (name == null || name.isBlank()) {
            throw new BadRequestException("Name is required.");
        }
        if (wmsUrl == null || wmsUrl.isBlank()) {
            throw new BadRequestException("WMS URL is required.");
        }
        boolean makeDefault = Boolean.TRUE.equals(defaultServer) || servers.count() == 0;
        if (makeDefault) {
            clearDefaultServers(server.getId());
        } else if (Boolean.FALSE.equals(defaultServer) && server.isDefaultServer()) {
            throw new ConflictException("Pick another GIS server as the default instead of unsetting this one.");
        }
        server.setCode(code);
        server.setName(name.trim());
        server.setWmsUrl(wmsUrl.trim());
        server.setWmtsUrl(blankToNull(wmtsUrl));
        server.setWfsUrl(blankToNull(wfsUrl));
        server.setRestUrl(blankToNull(restUrl));
        server.setWorkspaceDefault(blankToNull(workspaceDefault));
        if (restUsername != null) {
            server.setRestUsername(blankToNull(restUsername));
        }
        if (restPassword != null && !restPassword.isBlank()) {
            server.setRestPasswordEnc(crypto.encrypt(restPassword));
        }
        server.setEnabled(enabled == null || enabled);
        if (makeDefault) {
            server.setDefaultServer(true);
        } else if (defaultServer != null) {
            server.setDefaultServer(defaultServer);
        }
    }

    public static boolean restConfigured(GisServer server) {
        return server.getRestUrl() != null && !server.getRestUrl().isBlank()
                && server.getRestPasswordEnc() != null && !server.getRestPasswordEnc().isBlank();
    }

    private void applyLayer(MapLayer layer, Long gisServerId, String code, String label, String groupName,
            String wmsLayers, String format, Boolean transparent, Boolean baseLayer, int sortOrder,
            Boolean defaultVisible, BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter,
            String attribution, Boolean active, String sideIds, String viewParams) {
        if (label == null || label.isBlank()) {
            throw new BadRequestException("Label is required.");
        }
        if (wmsLayers == null || wmsLayers.isBlank()) {
            throw new BadRequestException("WMS layers name is required.");
        }
        if (minZoom != null && maxZoom != null && minZoom >= maxZoom) {
            throw new BadRequestException("Max zoom must be higher than Min zoom.",
                    Map.of("maxZoom", "Must be higher than Min zoom (" + minZoom + ")."));
        }
        layer.setGisServerId(gisServerId);
        layer.setCode(code);
        layer.setLabel(label.trim());
        layer.setGroupName(blankToNull(groupName));
        layer.setWmsLayers(wmsLayers.trim());
        layer.setFormat(format == null || format.isBlank() ? "image/png" : format.trim());
        layer.setTransparent(Boolean.TRUE.equals(transparent));
        layer.setBaseLayer(Boolean.TRUE.equals(baseLayer));
        layer.setSortOrder(sortOrder);
        layer.setDefaultVisible(defaultVisible == null || defaultVisible);
        layer.setDefaultOpacity(defaultOpacity == null ? BigDecimal.ONE : defaultOpacity);
        layer.setMinZoom(minZoom);
        layer.setMaxZoom(maxZoom);
        layer.setCqlFilter(blankToNull(cqlFilter));
        layer.setViewParams(blankToNull(viewParams));
        layer.setSideIds(normalizeSideIds(sideIds));
        layer.setAttribution(blankToNull(attribution));
        layer.setActive(active == null || active);
        if (layer.getWorkspace() == null || layer.getWorkspace().isBlank()) {
            layer.setWorkspace(com.gis.warplan.service.geoserver.GeoServerServiceAddresses.workspaceOf(wmsLayers));
        }
    }

    public String normalizeSideIds(String sideIds) {
        if (sideIds == null || sideIds.isBlank()) {
            return null;
        }
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        for (String part : sideIds.split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            long id;
            try {
                id = Long.parseLong(part.trim());
            } catch (NumberFormatException ex) {
                throw new BadRequestException("Side selection must use existing sides.",
                        Map.of("sideIds", "Choose sides from the list."));
            }
            if (!sides.existsById(id)) {
                throw new BadRequestException("Side " + id + " does not exist.",
                        Map.of("sideIds", "Choose sides from the list."));
            }
            ids.add(String.valueOf(id));
        }
        return ids.isEmpty() ? null : String.join(",", ids);
    }

    @Transactional
    public MapLayer saveLayer(MapLayer layer) {
        return layers.save(layer);
    }

    @Transactional
    public MapLayer saveLayerPresentation(MapLayer layer, Boolean elevationRaster, String styleName) {
        if (elevationRaster != null) {
            layer.setElevationRaster(elevationRaster);
        }
        if (styleName != null) {
            layer.setStyleName(styleName.isBlank() ? null : styleName.trim());
        }
        return layers.save(layer);
    }

    /**
     * The footprint stands in for the layer while the map is zoomed out past Min zoom. It needs Min
     * zoom and at least one place (from GeoServer features). West/South/East/North are not entered by
     * the user; they are filled from the places when saving.
     */
    public void validateFootprint(Boolean footprintEnabled, Integer minZoom, Integer footprintMinZoom,
            List<Map<String, Double>> points) {
        if (!Boolean.TRUE.equals(footprintEnabled)) {
            return;
        }
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        if (cleanPoints(points).isEmpty()) {
            errors.put("footprintPoints", "Read places from GeoServer, or turn the footprint off.");
        }
        if (minZoom == null) {
            errors.put("minZoom", "Set Min zoom. The footprint shows below it.");
        } else if (footprintMinZoom != null && footprintMinZoom >= minZoom) {
            errors.put("footprintMinZoom", "Must be lower than Min zoom (" + minZoom + ").");
        }
        if (!errors.isEmpty()) {
            String message = errors.containsKey("minZoom")
                    ? "The footprint needs a Min zoom."
                    : errors.containsKey("footprintPoints")
                            ? "The footprint needs places from GeoServer."
                            : "Check the footprint settings.";
            throw new BadRequestException(message, errors);
        }
    }

    @Transactional
    public MapLayer saveFootprint(MapLayer layer, Boolean footprintEnabled, Integer footprintMinZoom,
            Integer footprintMaxZoom, String footprintIcon, List<Map<String, Double>> points) {
        List<Map<String, Double>> clean = cleanPoints(points);
        validateFootprint(footprintEnabled, layer.getMinZoom(), footprintMinZoom, clean);
        layer.setFootprintEnabled(Boolean.TRUE.equals(footprintEnabled));
        layer.setFootprintMinZoom(footprintMinZoom);
        layer.setFootprintMaxZoom(footprintMaxZoom);
        layer.setFootprintIcon(blankToNull(footprintIcon));
        if (!Boolean.TRUE.equals(footprintEnabled)) {
            layer.setFootprintPoints(null);
            layer.setWest(null);
            layer.setSouth(null);
            layer.setEast(null);
            layer.setNorth(null);
            return layers.save(layer);
        }
        double[] box = unionOf(clean);
        layer.setFootprintPoints(writePoints(clean));
        layer.setWest(box[0]);
        layer.setSouth(box[1]);
        layer.setEast(box[2]);
        layer.setNorth(box[3]);
        return layers.save(layer);
    }

    public List<Map<String, Double>> readPoints(MapLayer layer) {
        if (layer == null) {
            return List.of();
        }
        List<Map<String, Double>> stored = parsePoints(layer.getFootprintPoints());
        if (!stored.isEmpty()) {
            return stored;
        }
        if (layer.getWest() == null || layer.getSouth() == null || layer.getEast() == null || layer.getNorth() == null) {
            return List.of();
        }
        Map<String, Double> centre = new LinkedHashMap<>();
        centre.put("lon", (layer.getWest() + layer.getEast()) / 2.0);
        centre.put("lat", (layer.getSouth() + layer.getNorth()) / 2.0);
        centre.put("west", layer.getWest());
        centre.put("south", layer.getSouth());
        centre.put("east", layer.getEast());
        centre.put("north", layer.getNorth());
        return List.of(centre);
    }

    private List<Map<String, Double>> parsePoints(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return cleanPoints(json.readValue(raw, POINTS_TYPE));
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String writePoints(List<Map<String, Double>> points) {
        List<Map<String, Double>> clean = cleanPoints(points);
        if (clean.isEmpty()) {
            return null;
        }
        try {
            return json.writeValueAsString(clean);
        } catch (Exception ex) {
            throw new BadRequestException("Footprint places could not be saved.");
        }
    }

    private static List<Map<String, Double>> cleanPoints(List<Map<String, Double>> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        List<Map<String, Double>> out = new ArrayList<>();
        for (Map<String, Double> row : points) {
            if (row == null) {
                continue;
            }
            Double lon = number(row.get("lon"));
            Double lat = number(row.get("lat"));
            if (lon == null || lat == null || lon < -180 || lon > 180 || lat < -90 || lat > 90) {
                continue;
            }
            Double west = number(row.get("west"));
            Double south = number(row.get("south"));
            Double east = number(row.get("east"));
            Double north = number(row.get("north"));
            if (west == null || south == null || east == null || north == null || west > east || south > north) {
                west = lon;
                south = lat;
                east = lon;
                north = lat;
            }
            Map<String, Double> clean = new LinkedHashMap<>();
            clean.put("lon", lon);
            clean.put("lat", lat);
            clean.put("west", west);
            clean.put("south", south);
            clean.put("east", east);
            clean.put("north", north);
            out.add(clean);
            if (out.size() >= 200) {
                break;
            }
        }
        return out;
    }

    private static double[] unionOf(List<Map<String, Double>> points) {
        double west = points.get(0).get("west");
        double south = points.get(0).get("south");
        double east = points.get(0).get("east");
        double north = points.get(0).get("north");
        for (Map<String, Double> point : points) {
            west = Math.min(west, point.get("west"));
            south = Math.min(south, point.get("south"));
            east = Math.max(east, point.get("east"));
            north = Math.max(north, point.get("north"));
        }
        return new double[] { west, south, east, north };
    }

    private static Double number(Object value) {
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            return Double.isFinite(raw) ? raw : null;
        }
        return null;
    }

    private void clearDefaultServers(Long keepId) {
        for (GisServer other : servers.findAll()) {
            if (other.isDefaultServer() && (keepId == null || !other.getId().equals(keepId))) {
                other.setDefaultServer(false);
                servers.saveAndFlush(other);
            }
        }
    }

    private void requireServer(Long id) {
        if (id == null || !servers.existsById(id)) {
            throw new BadRequestException("GIS server " + id + " does not exist.");
        }
    }

    private static String normalizeCrs(String requested, String current, String fallback) {
        String value = requested == null || requested.isBlank() ? (current == null || current.isBlank() ? fallback : current) : requested.trim().toUpperCase(java.util.Locale.ROOT);
        if (!value.equals("EPSG:4326") && !value.equals("EPSG:3857")) {
            throw new BadRequestException("The map can use EPSG:4326 or EPSG:3857.");
        }
        return value;
    }

    private static String requireCode(String code) {
        if (code == null || code.isBlank()) {
            throw new BadRequestException("Code is required.");
        }
        return code.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record GroupMemberConfig(Long id, String code, String label, String wmsLayers, int sortOrder,
            String styleName, boolean defaultVisible, BigDecimal defaultOpacity, boolean transparent, boolean baseLayer,
            Integer minZoom, Integer maxZoom, String cqlFilter, String viewParams, String sideIds,
            boolean footprintEnabled, Integer footprintMinZoom,
            Integer footprintMaxZoom, String footprintIcon, List<Map<String, Double>> footprintPoints) {
    }

    public record GroupConfig(Long id, String code, String label, String wmsLayers, int sortOrder,
            boolean defaultVisible, boolean transparent, boolean baseLayer, String sideIds,
            List<GroupMemberConfig> members) {
    }

    public record MapConfigSnapshot(GisServer server, List<MapLayer> layers, MapViewDefaults view,
            List<GroupConfig> groups) {
    }
}
