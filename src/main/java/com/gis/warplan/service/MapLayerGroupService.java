package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapLayerGroup;
import com.gis.warplan.domain.MapLayerGroupMember;
import com.gis.warplan.repository.MapLayerGroupMemberRepository;
import com.gis.warplan.repository.MapLayerGroupRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.NotFoundException;

@Service
public class MapLayerGroupService {

    private final MapLayerGroupRepository groups;
    private final MapLayerGroupMemberRepository members;
    private final MapLayerRepository layers;
    private final MapCatalogService catalog;
    private final AuditService audit;
    private final DomainEventPublisher realtime;

    public MapLayerGroupService(MapLayerGroupRepository groups, MapLayerGroupMemberRepository members,
            MapLayerRepository layers, MapCatalogService catalog, AuditService audit, DomainEventPublisher realtime) {
        this.groups = groups;
        this.members = members;
        this.layers = layers;
        this.catalog = catalog;
        this.audit = audit;
        this.realtime = realtime;
    }

    private void notifyMap(Long id, String message) {
        if (catalog.catalogBatchOpen()) {
            return;
        }
        realtime.emit(RealtimeEventTypes.MAP_CATALOG_CHANGED, "MapLayerGroup", id, null, null, null, message, Map.of(),
                Audience.map());
    }

    @Transactional(readOnly = true)
    public List<MapLayerGroup> list() {
        return groups.findAllByOrderBySortOrderAscIdAsc();
    }

    @Transactional(readOnly = true)
    public List<MapLayerGroup> listActive() {
        return groups.findByActiveTrueOrderBySortOrderAscIdAsc();
    }

    @Transactional(readOnly = true)
    public MapLayerGroup get(Long id) {
        return groups.findById(id).orElseThrow(() -> new NotFoundException("Layer group not found."));
    }

    @Transactional(readOnly = true)
    public List<MapLayerGroupMember> membersOf(Long groupId) {
        return members.findByGroupIdOrderBySortOrderAscIdAsc(groupId);
    }

    @Transactional
    public MapLayerGroup create(Long gisServerId, String code, String label, String gsLayerGroupName, Integer sortOrder,
            Boolean defaultVisible, Boolean active, Boolean transparent, Boolean baseLayer,
            List<MemberInput> memberInputs, boolean syncToGeoServer) {
        return create(gisServerId, code, label, gsLayerGroupName, sortOrder, defaultVisible, active, transparent,
                baseLayer, null, memberInputs, syncToGeoServer);
    }

    @Transactional
    public MapLayerGroup create(Long gisServerId, String code, String label, String gsLayerGroupName, Integer sortOrder,
            Boolean defaultVisible, Boolean active, Boolean transparent, Boolean baseLayer, String sideIds,
            List<MemberInput> memberInputs, boolean syncToGeoServer) {
        catalog.getServer(gisServerId);
        String trimmed = requireCode(code);
        if (groups.findByCodeIgnoreCase(trimmed).isPresent()) {
            throw new ConflictException("A layer group with this code already exists.");
        }
        if (label != null && !label.isBlank()
                && groups.findByGisServerIdAndLabelIgnoreCase(gisServerId, label.trim()).isPresent()) {
            throw new ConflictException("A layer group with this name already exists for this server.");
        }
        MapLayerGroup group = new MapLayerGroup();
        apply(group, gisServerId, trimmed, label, sortOrder == null ? nextGroupOrder() : sortOrder, defaultVisible,
                active, transparent, baseLayer);
        group.setSideIds(catalog.normalizeSideIds(sideIds));
        MapLayerGroup saved = groups.save(group);
        replaceMembers(saved, memberInputs);
        audit.record("CREATE", "MapLayerGroup", saved.getId(), "Layer group " + saved.getCode() + " created", Map.of());
        notifyMap(saved.getId(), "A layer group was created.");
        return saved;
    }

    @Transactional
    public MapLayerGroup update(Long id, Long gisServerId, String code, String label, String gsLayerGroupName,
            Integer sortOrder, Boolean defaultVisible, Boolean active, Boolean transparent, Boolean baseLayer,
            List<MemberInput> memberInputs, boolean syncToGeoServer) {
        return update(id, gisServerId, code, label, gsLayerGroupName, sortOrder, defaultVisible, active, transparent,
                baseLayer, null, memberInputs, syncToGeoServer);
    }

    @Transactional
    public MapLayerGroup update(Long id, Long gisServerId, String code, String label, String gsLayerGroupName,
            Integer sortOrder, Boolean defaultVisible, Boolean active, Boolean transparent, Boolean baseLayer,
            String sideIds, List<MemberInput> memberInputs, boolean syncToGeoServer) {
        MapLayerGroup group = get(id);
        catalog.getServer(gisServerId);
        String trimmed = requireCode(code);
        groups.findByCodeIgnoreCase(trimmed).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw new ConflictException("A layer group with this code already exists.");
        });
        if (label != null && !label.isBlank()) {
            groups.findByGisServerIdAndLabelIgnoreCase(gisServerId, label.trim())
                    .filter(other -> !other.getId().equals(id))
                    .ifPresent(other -> {
                        throw new ConflictException("A layer group with this name already exists for this server.");
                    });
        }
        apply(group, gisServerId, trimmed, label, sortOrder == null ? group.getSortOrder() : sortOrder, defaultVisible,
                active, transparent, baseLayer);
        group.setSideIds(catalog.normalizeSideIds(sideIds));
        MapLayerGroup saved = groups.save(group);
        if (memberInputs != null) {
            replaceMembers(saved, memberInputs);
        }
        audit.record("UPDATE", "MapLayerGroup", saved.getId(), "Layer group " + saved.getCode() + " updated", Map.of());
        notifyMap(saved.getId(), "A layer group was updated.");
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        MapLayerGroup group = get(id);
        members.deleteByGroupId(id);
        groups.delete(group);
        audit.record("DELETE", "MapLayerGroup", id, "Layer group " + group.getCode() + " deleted", Map.of());
        notifyMap(id, "A layer group was deleted.");
    }

    @Transactional
    public MapLayerGroup upsertFromPublish(Long gisServerId, String groupCode, String label, String gsLayerGroupName,
            List<Long> mapLayerIds) {
        return upsertFromPublish(gisServerId, groupCode, label, gsLayerGroupName, mapLayerIds, false);
    }

    /**
     * Groups are stored only in Warplan. {@code syncToGeoServer} is ignored.
     */
    @Transactional
    public MapLayerGroup upsertFromPublish(Long gisServerId, String groupCode, String label, String gsLayerGroupName,
            List<Long> mapLayerIds, boolean syncToGeoServer) {
        MapLayerGroup group = resolveExisting(gisServerId, groupCode, label).orElseGet(MapLayerGroup::new);
        boolean creating = group.getId() == null;
        String code = creating ? uniqueCode(slug(groupCode == null || groupCode.isBlank() ? label : groupCode))
                : group.getCode();
        String resolvedLabel = label == null || label.isBlank()
                ? (group.getLabel() == null || group.getLabel().isBlank() ? code : group.getLabel())
                : label.trim();
        apply(group, gisServerId, code, resolvedLabel,
                creating ? nextGroupOrder() : group.getSortOrder(), creating ? true : group.isDefaultVisible(), true,
                creating ? true : group.isTransparent(), creating ? false : group.isBaseLayer());
        MapLayerGroup saved = groups.save(group);
        // GeoServer and publish jobs list members bottom-first, so the last one draws on top.
        List<MemberInput> inputs = new ArrayList<>();
        int order = MapCatalogService.ORDER_STEP;
        for (Long layerId : mapLayerIds) {
            inputs.add(new MemberInput(layerId, order, null));
            order += MapCatalogService.ORDER_STEP;
        }
        replaceMembers(saved, inputs);
        return saved;
    }

    /** A new group draws above every group that already exists. */
    @Transactional(readOnly = true)
    public int nextGroupOrder() {
        return groups.maxSortOrder() + MapCatalogService.ORDER_STEP;
    }

    /**
     * Save the member order shown in Map Layers. {@code layerIdsTopFirst} starts with the layer drawn on top.
     * Members left out keep their relative order underneath.
     */
    @Transactional
    public void reorderMembers(Long groupId, List<Long> layerIdsTopFirst) {
        MapLayerGroup group = get(groupId);
        Map<Long, MapLayerGroupMember> byLayer = new java.util.LinkedHashMap<>();
        List<MapLayerGroupMember> current = new ArrayList<>(membersOf(groupId));
        current.sort(java.util.Comparator.comparingInt(MapLayerGroupMember::getSortOrder).reversed()
                .thenComparing(MapLayerGroupMember::getId));
        current.forEach(member -> byLayer.put(member.getMapLayerId(), member));
        List<MapLayerGroupMember> ordered = new ArrayList<>();
        if (layerIdsTopFirst != null) {
            for (Long layerId : layerIdsTopFirst) {
                MapLayerGroupMember member = layerId == null ? null : byLayer.remove(layerId);
                if (member != null) {
                    ordered.add(member);
                }
            }
        }
        ordered.addAll(byLayer.values());
        members.saveAll(MapCatalogService.renumberTopFirst(ordered, MapLayerGroupMember::getSortOrder,
                MapLayerGroupMember::setSortOrder));
        audit.record("UPDATE", "MapLayerGroup", group.getId(), "Layer order changed in " + group.getCode(), Map.of());
        notifyMap(group.getId(), "Layer group order changed.");
    }

    /**
     * Resolve an existing group by code or label (case-insensitive) for the server, or create one.
     * Merges {@code mapLayerIds} into the group without removing current members.
     * Prevents duplicate group names on the same GIS server.
     */
    @Transactional
    public String assignLayers(Long gisServerId, String typedName, List<Long> mapLayerIds, boolean syncToGeoServer) {
        if (typedName == null || typedName.isBlank()) {
            throw new BadRequestException("Group name is required.");
        }
        if (mapLayerIds == null || mapLayerIds.isEmpty()) {
            throw new BadRequestException("At least one layer is required.");
        }
        String trimmed = typedName.trim();
        MapLayerGroup group = resolveExisting(gisServerId, trimmed, trimmed).orElseGet(MapLayerGroup::new);
        boolean creating = group.getId() == null;
        if (creating) {
            apply(group, gisServerId, uniqueCode(slug(trimmed)), trimmed, nextGroupOrder(), true, true, true, false);
        } else {
            group.setGsLayerGroupName(null);
        }
        group = groups.save(group);
        List<MapLayerGroupMember> current = new ArrayList<>(membersOf(group.getId()));
        current.sort(java.util.Comparator.comparingInt(MapLayerGroupMember::getSortOrder).reversed()
                .thenComparing(MapLayerGroupMember::getId));
        // Newly added layers go on top, in the order they were picked. Layers already here keep their order.
        java.util.LinkedHashSet<Long> topFirst = new java.util.LinkedHashSet<>();
        Set<Long> existing = new HashSet<>();
        current.forEach(member -> existing.add(member.getMapLayerId()));
        for (Long layerId : mapLayerIds) {
            if (layerId != null && !existing.contains(layerId)) {
                topFirst.add(layerId);
            }
        }
        current.forEach(member -> topFirst.add(member.getMapLayerId()));
        List<MemberInput> inputs = new ArrayList<>();
        int order = topFirst.size() * MapCatalogService.ORDER_STEP;
        for (Long layerId : topFirst) {
            inputs.add(new MemberInput(layerId, order, null));
            order -= MapCatalogService.ORDER_STEP;
        }
        replaceMembers(group, inputs);
        return null;
    }

    /**
     * Put the chosen layers in one group on each of their GIS servers.
     * An existing group with that name is reused. Other groups lose these layers.
     */
    @Transactional
    public Map<String, Object> placeLayersInGroup(List<Long> layerIds, String groupName, boolean syncToGeoServer) {
        if (groupName == null || groupName.isBlank()) {
            throw new BadRequestException("Group name is required.");
        }
        if (layerIds == null || layerIds.isEmpty()) {
            throw new BadRequestException("Select at least one layer.");
        }
        String trimmed = groupName.trim();
        java.util.Map<Long, List<Long>> byServer = new java.util.LinkedHashMap<>();
        for (Long layerId : layerIds) {
            if (layerId == null) {
                continue;
            }
            MapLayer layer = layers.findById(layerId).orElse(null);
            if (layer == null) {
                continue;
            }
            byServer.computeIfAbsent(layer.getGisServerId(), ignored -> new ArrayList<>()).add(layer.getId());
        }
        if (byServer.isEmpty()) {
            throw new BadRequestException("None of the selected layers exist.");
        }
        int placed = 0;
        List<String> warnings = new ArrayList<>();
        for (java.util.Map.Entry<Long, List<Long>> entry : byServer.entrySet()) {
            String note = assignLayers(entry.getKey(), trimmed, entry.getValue(), syncToGeoServer);
            if (note != null && !note.isBlank()) {
                warnings.add(note);
            }
            MapLayerGroup target = resolveExisting(entry.getKey(), trimmed, trimmed).orElse(null);
            if (target != null) {
                java.util.Set<Long> moving = new java.util.HashSet<>(entry.getValue());
                for (MapLayerGroup other : groups.findByGisServerIdOrderBySortOrderAscIdAsc(entry.getKey())) {
                    if (other.getId().equals(target.getId())) {
                        continue;
                    }
                    for (MapLayerGroupMember member : membersOf(other.getId())) {
                        if (moving.contains(member.getMapLayerId())) {
                            members.delete(member);
                        }
                    }
                }
            }
            placed += entry.getValue().size();
        }
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("placed", placed);
        result.put("warnings", warnings);
        return result;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<MapLayerGroup> resolveExisting(Long gisServerId, String codeOrLabel, String label) {
        if (codeOrLabel != null && !codeOrLabel.isBlank()) {
            var byCode = groups.findByCodeIgnoreCase(codeOrLabel.trim());
            if (byCode.isPresent() && byCode.get().getGisServerId().equals(gisServerId)) {
                return byCode;
            }
        }
        String labelValue = label != null && !label.isBlank() ? label.trim() : codeOrLabel;
        if (labelValue != null && !labelValue.isBlank()) {
            return groups.findByGisServerIdAndLabelIgnoreCase(gisServerId, labelValue);
        }
        return java.util.Optional.empty();
    }

    private String uniqueCode(String base) {
        String code = base == null || base.isBlank() ? "group" : base;
        int i = 2;
        String candidate = code;
        while (groups.findByCodeIgnoreCase(candidate).isPresent()) {
            candidate = code + "-" + i++;
        }
        return candidate;
    }

    private static String slug(String value) {
        String cleaned = value == null ? "group" : value.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9_\\-]+", "-")
                .replaceAll("^-+|-+$", "");
        return cleaned.isBlank() ? "group" : cleaned;
    }

    /**
     * Keep existing membership rows and update them. Inserting a replacement before the old row
     * is deleted hits the unique (group, layer) key and every save looks like a conflict.
     */
    private void replaceMembers(MapLayerGroup group, List<MemberInput> memberInputs) {
        Map<Long, MapLayerGroupMember> current = new HashMap<>();
        for (MapLayerGroupMember member : members.findByGroupIdOrderBySortOrderAscIdAsc(group.getId())) {
            current.put(member.getMapLayerId(), member);
        }
        Set<Long> keep = new HashSet<>();
        // A member sent without an order keeps its list position: the first one draws on top.
        int fallbackOrder = (memberInputs == null ? 0 : memberInputs.size()) * MapCatalogService.ORDER_STEP;
        if (memberInputs != null) {
            for (MemberInput input : memberInputs) {
                if (input == null || input.mapLayerId() == null || !keep.add(input.mapLayerId())) {
                    continue;
                }
                MapLayer layer = layers.findById(input.mapLayerId())
                        .orElseThrow(() -> new BadRequestException("Map layer " + input.mapLayerId() + " does not exist."));
                if (!layer.getGisServerId().equals(group.getGisServerId())) {
                    throw new BadRequestException("Layer " + layer.getCode() + " belongs to a different GIS server.");
                }
                MapLayerGroupMember member = current.get(input.mapLayerId());
                if (member == null) {
                    member = new MapLayerGroupMember();
                    member.setGroupId(group.getId());
                    member.setMapLayerId(input.mapLayerId());
                }
                member.setSortOrder(input.sortOrder() == null ? fallbackOrder : input.sortOrder());
                member.setStyleName(blankToNull(input.styleName()));
                members.save(member);
                fallbackOrder -= MapCatalogService.ORDER_STEP;
            }
        }
        for (MapLayerGroupMember member : current.values()) {
            if (!keep.contains(member.getMapLayerId())) {
                members.delete(member);
            }
        }
    }

    private void apply(MapLayerGroup group, Long gisServerId, String code, String label, int sortOrder,
            Boolean defaultVisible, Boolean active, Boolean transparent, Boolean baseLayer) {
        if (label == null || label.isBlank()) {
            throw new BadRequestException("Label is required.");
        }
        group.setGisServerId(gisServerId);
        group.setCode(code);
        group.setLabel(label.trim());
        group.setGsLayerGroupName(null);
        group.setSortOrder(sortOrder);
        group.setDefaultVisible(Boolean.TRUE.equals(defaultVisible));
        group.setTransparent(transparent == null || transparent);
        group.setBaseLayer(Boolean.TRUE.equals(baseLayer));
        group.setActive(active == null || active);
    }

    /** Apply import-time defaults onto an existing group without changing members. */
    @Transactional
    public MapLayerGroup applyImportDefaults(Long groupId, Boolean transparent, Boolean active, Boolean defaultVisible,
            Boolean baseLayer) {
        MapLayerGroup group = get(groupId);
        if (transparent != null) {
            group.setTransparent(transparent);
        }
        if (active != null) {
            group.setActive(active);
        }
        if (defaultVisible != null) {
            group.setDefaultVisible(defaultVisible);
        }
        if (baseLayer != null) {
            group.setBaseLayer(baseLayer);
        }
        return groups.save(group);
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

    public record MemberInput(Long mapLayerId, Integer sortOrder, String styleName) {
    }

    public record GroupSnapshot(MapLayerGroup group, List<MapLayerGroupMember> members, List<MapLayer> layers) {
    }

    @Transactional(readOnly = true)
    public List<GroupSnapshot> activeSnapshots() {
        List<GroupSnapshot> out = new ArrayList<>();
        for (MapLayerGroup group : listActive()) {
            List<MapLayerGroupMember> memberRows = membersOf(group.getId());
            List<MapLayer> layerRows = new ArrayList<>();
            for (MapLayerGroupMember member : memberRows) {
                layers.findById(member.getMapLayerId()).ifPresent(layerRows::add);
            }
            out.add(new GroupSnapshot(group, memberRows, layerRows));
        }
        return out;
    }
}
