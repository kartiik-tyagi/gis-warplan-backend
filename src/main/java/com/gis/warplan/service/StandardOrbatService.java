package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class StandardOrbatService {

    private static final Logger log = LogManager.getLogger(StandardOrbatService.class);

    private static final String[] MISC_KEYS = { "lrv", "radars", "sagw", "uav", "ucav" };
    private static final String[] MISC_CODES = {
            FunctionalityCodes.MANAGE_LRV,
            FunctionalityCodes.MANAGE_RADAR,
            FunctionalityCodes.MANAGE_SAGW,
            FunctionalityCodes.MANAGE_UAV,
            FunctionalityCodes.MANAGE_UCAV
    };

    private final StandardOrbatRepository orbats;
    private final SideRepository sides;
    private final OrbatSupport support;
    private final AccessService access;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final DomainEventPublisher realtime;

    public StandardOrbatService(StandardOrbatRepository orbats, SideRepository sides, OrbatSupport support,
            AccessService access, AuditService audit, ObjectMapper objectMapper, DomainEventPublisher realtime) {
        this.orbats = orbats;
        this.sides = sides;
        this.support = support;
        this.access = access;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.realtime = realtime;
    }

    @Transactional(readOnly = true)
    public StandardOrbat get(Long sideId) {
        List<String> codes = new ArrayList<>();
        codes.add(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        codes.add(FunctionalityCodes.VIEW_ORBAT);
        codes.add(FunctionalityCodes.MARK_AS_USER);
        codes.add(FunctionalityCodes.MANAGE_PLAYING_ORBAT);
        codes.add(FunctionalityCodes.MANAGE_ALLIANCE);
        codes.add(FunctionalityCodes.MANAGE_USERS);
        codes.addAll(FunctionalityCodes.STANDARD_DATA_BOOKS);
        access.requireAnyFunctionality(codes.toArray(String[]::new));
        side(sideId);
        access.requireOrbatSideAccess(sideId);
        return find(sideId);
    }

    @Transactional
    public Created create(Long sideId) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        Side side = side(sideId);
        access.requireSideScope(sideId);
        List<StandardOrbat> existing = orbats.findBySideId(sideId);
        if (!existing.isEmpty()) {
            return new Created(existing.get(0), false);
        }
        return new Created(createRootIfAbsent(side), true);
    }

    /**
     * Inserts the side root when the side has no standard ORBAT. Callers have already checked access.
     * Returns the existing row when one is already there. When {@code required} is false and the SIDE
     * node type is missing, the side is left without an ORBAT.
     */
    @Transactional
    public StandardOrbat createRootIfAbsent(Side side) {
        return createRootIfAbsent(side, true);
    }

    @Transactional
    public StandardOrbat createRootIfAbsent(Side side, boolean required) {
        List<StandardOrbat> existing = orbats.findBySideId(side.getId());
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        if (!SideService.KIND_SIDE.equals(side.getKind())) {
            throw new BadRequestException("Only a side has a standard ORBAT.");
        }
        Long typeId = support.idOf(NodeTypeService.CODE_SIDE);
        if (typeId == null) {
            if (!required) {
                log.info("standard_orbat.skipped sideId={} reason=SIDE node type is missing", side.getId());
                return null;
            }
            throw new BadRequestException("Import or create node type SIDE first.");
        }
        StandardOrbat orbat = new StandardOrbat();
        orbat.setName(side.getName());
        orbat.setSideId(side.getId());
        orbat.setOrbatJson(OrbatSupport.document(List.of(OrbatSupport.rootNode(side.getName(), side.getId(), typeId))));
        orbat.setMetadata(new LinkedHashMap<>());
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        StandardOrbat saved = orbats.saveAndFlush(orbat);
        log.info("standard_orbat.created id={} sideId={}", saved.getId(), side.getId());
        audit.record("CREATE", "StandardOrbat", saved.getId(), "Standard ORBAT created for " + side.getName(),
                Map.of("sideId", side.getId()));
        return saved;
    }

    /**
     * Saves the tree and/or metadata. Pass {@code orbatJson} null to update only metadata
     * without re-validating ORBAT node fields. Permissions are checked per changed section.
     */
    @Transactional
    public StandardOrbat update(Long sideId, Map<String, Object> orbatJson, Map<String, Object> metadata, Long version) {
        side(sideId);
        // Writes stay on Manage standard ORBAT (Side Apex / Administrator), not View ORBAT.
        access.requireSideScope(sideId);
        StandardOrbat orbat = find(sideId);
        if (!Objects.equals(orbat.getVersion(), version)) {
            throw new ConflictException("The standard ORBAT was changed by someone else. Reload and try again.");
        }
        if (orbatJson == null && metadata == null) {
            throw new BadRequestException("Provide orbatJson and/or metadata.");
        }

        boolean treeChanged = orbatJson != null && !sameJson(orbat.getOrbatJson(), orbatJson);
        if (treeChanged) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
        if (metadata != null) {
            requireMetadataPermissions(orbat.getMetadata(), metadata);
        }
        if (!treeChanged && metadata == null) {
            throw new BadRequestException("Provide orbatJson and/or metadata.");
        }
        if (!treeChanged && orbatJson != null && metadata == null) {
            // Caller sent an unchanged tree and no metadata — nothing to do, but still ok.
            return orbat;
        }
        if (treeChanged || metadata != null) {
            // At least one change; ensure the caller held some write right (tree or book).
            if (!treeChanged && !access.isAdministrator() && !holdsAnyBookWrite()) {
                // requireMetadataPermissions already threw if a book changed without rights.
            }
        }

        int nodes = OrbatSupport.nodesOf(orbat.getOrbatJson()).size();
        if (treeChanged) {
            List<Map<String, Object>> validated = support.validate(orbatJson);
            syncSideName(sideId, validated);
            nodes = validated.size();
            orbat.setOrbatJson(orbatJson);
            orbat.setName(side(sideId).getName());
        }
        if (metadata != null) {
            orbat.setMetadata(metadata);
        }
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        StandardOrbat saved = orbats.saveAndFlush(orbat);
        log.info("standard_orbat.updated id={} sideId={} version={} metadataOnly={}", saved.getId(), sideId,
                saved.getVersion(), !treeChanged);
        audit.record("UPDATE", "StandardOrbat", saved.getId(), "Standard ORBAT saved for side " + sideId,
                Map.of("sideId", sideId, "nodes", nodes, "version", saved.getVersion(), "metadataOnly", !treeChanged));
        realtime.emit(RealtimeEventTypes.STANDARD_ORBAT_UPDATED, "StandardOrbat", saved.getId(), null, sideId,
                saved.getVersion(), "Standard ORBAT for this side was updated.", Map.of("name", saved.getName()),
                Audience.standardOrbat(sideId));
        return saved;
    }

    private void requireMetadataPermissions(Map<String, Object> existing, Map<String, Object> incoming) {
        Map<String, Object> oldStd = stdOf(existing);
        Map<String, Object> newStd = stdOf(incoming);

        if (!sameJson(oldStd.get("air"), newStd.get("air"))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_AIR);
        }
        if (!sameJson(oldStd.get("land"), newStd.get("land"))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_LAND);
        }
        if (!sameJson(oldStd.get("naval"), newStd.get("naval"))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_NAVAL);
        }

        Map<String, Object> oldMisc = mapOf(oldStd.get("misc"));
        Map<String, Object> newMisc = mapOf(newStd.get("misc"));
        for (int i = 0; i < MISC_KEYS.length; i++) {
            if (!sameJson(oldMisc.get(MISC_KEYS[i]), newMisc.get(MISC_KEYS[i]))) {
                access.requireFunctionality(MISC_CODES[i]);
            }
        }

        // Arsenal weapons: require the service permission for changed AIR/LAND/NAVAL rows.
        requireArsenalPermissions(oldStd.get("arsenal"), newStd.get("arsenal"));

        // Any other std key (or top-level metadata outside std) that changed needs the tree permission.
        if (!sameJson(stripKnownBooks(oldStd), stripKnownBooks(newStd))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
        Map<String, Object> oldRest = withoutStd(existing);
        Map<String, Object> newRest = withoutStd(incoming);
        if (!sameJson(oldRest, newRest)) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
    }

    @SuppressWarnings("unchecked")
    private void requireArsenalPermissions(Object oldRaw, Object newRaw) {
        Map<String, Object> oldArsenal = mapOf(oldRaw);
        Map<String, Object> newArsenal = mapOf(newRaw);
        List<Map<String, Object>> oldWeapons = listOfMaps(oldArsenal.get("weapons"));
        List<Map<String, Object>> newWeapons = listOfMaps(newArsenal.get("weapons"));
        if (sameJson(oldWeapons, newWeapons) && sameJson(oldArsenal.get("categories"), newArsenal.get("categories"))) {
            return;
        }
        // Compare by service: any change among weapons of a service needs that service permission.
        for (String service : List.of("AIR", "LAND", "NAVAL")) {
            List<Map<String, Object>> oldSvc = weaponsForService(oldWeapons, service);
            List<Map<String, Object>> newSvc = weaponsForService(newWeapons, service);
            if (!sameJson(oldSvc, newSvc)) {
                access.requireFunctionality(switch (service) {
                    case "AIR" -> FunctionalityCodes.MANAGE_AIR;
                    case "LAND" -> FunctionalityCodes.MANAGE_LAND;
                    default -> FunctionalityCodes.MANAGE_NAVAL;
                });
            }
        }
        // Legacy categories blob (should be empty now) — treat as tree permission if present and changed.
        if (!sameJson(oldArsenal.get("categories"), newArsenal.get("categories"))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
    }

    private static List<Map<String, Object>> weaponsForService(List<Map<String, Object>> weapons, String service) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : weapons) {
            if (service.equalsIgnoreCase(String.valueOf(row.getOrDefault("service", "")))) {
                rows.add(row);
            }
        }
        return rows;
    }

    private boolean holdsAnyBookWrite() {
        for (String code : FunctionalityCodes.STANDARD_DATA_BOOKS) {
            if (access.hasFunctionality(code)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stdOf(Map<String, Object> metadata) {
        if (metadata == null) {
            return Map.of();
        }
        Object std = metadata.get("std");
        return mapOf(std);
    }

    private static Map<String, Object> withoutStd(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(metadata);
        copy.remove("std");
        return copy;
    }

    private static Map<String, Object> stripKnownBooks(Map<String, Object> std) {
        if (std == null || std.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(std);
        copy.remove("air");
        copy.remove("land");
        copy.remove("naval");
        copy.remove("misc");
        copy.remove("arsenal");
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                rows.add((Map<String, Object>) map);
            }
        }
        return rows;
    }

    private boolean sameJson(Object left, Object right) {
        if (Objects.equals(left, right)) {
            return true;
        }
        if (left == null || right == null) {
            // null vs empty map/list — treat empty as equivalent to missing for books
            if (isEmptyValue(left) && isEmptyValue(right)) {
                return true;
            }
            return false;
        }
        try {
            return objectMapper.valueToTree(left).equals(objectMapper.valueToTree(right));
        } catch (Exception exception) {
            throw new ForbiddenException("The standard data could not be compared for permission checks.");
        }
    }

    private static boolean isEmptyValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        if (value instanceof List<?> list) {
            return list.isEmpty();
        }
        return false;
    }

    /** The root node is the side, so its name is the side name. */
    private void syncSideName(Long sideId, List<Map<String, Object>> nodes) {
        Map<String, Object> root = nodes.stream().filter(node -> node.get("parentId") == null).findFirst().orElse(null);
        if (root == null || !(root.get("name") instanceof String name) || name.isBlank()) {
            return;
        }
        Side side = side(sideId);
        if (name.equals(side.getName())) {
            return;
        }
        boolean taken = sides.findByName(name).stream()
                .anyMatch(other -> !other.getId().equals(sideId) && Objects.equals(other.getGameId(), side.getGameId()));
        if (taken) {
            throw new ConflictException("A side with this name already exists.");
        }
        side.setName(name);
        sides.save(side);
    }

    private Side side(Long sideId) {
        return sides.findById(sideId).orElseThrow(() -> new NotFoundException("Side not found."));
    }

    private StandardOrbat find(Long sideId) {
        List<StandardOrbat> found = orbats.findBySideId(sideId);
        if (found.isEmpty()) {
            throw new NotFoundException("The side has no standard ORBAT yet.");
        }
        return found.get(0);
    }

    public record Created(StandardOrbat orbat, boolean created) {
    }
}
