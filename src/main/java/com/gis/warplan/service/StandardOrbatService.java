package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
    private final ForceServiceLookup forceServices;
    private final RootCatalogueService rootCatalogue;
    private final MiscCatalogueValidator miscCatalogues;
    private final LandResourceValidator landResources;
    private final AirWeaponValidator airWeapons;

    public StandardOrbatService(StandardOrbatRepository orbats, SideRepository sides, OrbatSupport support,
            AccessService access, AuditService audit, ObjectMapper objectMapper, DomainEventPublisher realtime,
            ForceServiceLookup forceServices, RootCatalogueService rootCatalogue,
            MiscCatalogueValidator miscCatalogues, LandResourceValidator landResources,
            AirWeaponValidator airWeapons) {
        this.landResources = landResources;
        this.airWeapons = airWeapons;
        this.orbats = orbats;
        this.sides = sides;
        this.support = support;
        this.access = access;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.realtime = realtime;
        this.forceServices = forceServices;
        this.rootCatalogue = rootCatalogue;
        this.miscCatalogues = miscCatalogues;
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
        codes.add(FunctionalityCodes.DEPLOY_RADAR_SAGW);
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
        rootCatalogue.ensureSide();
        return new Created(createRootIfAbsent(side), true);
    }

    /**
     * Inserts the side root when the side has no standard ORBAT. Callers have already checked access.
     * Returns the existing row when one is already there. The SIDE node type must already exist.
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
        if (orbatJson != null) {
            // Writes stay on Manage standard ORBAT (Side Apex / Administrator), not View ORBAT.
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
        side(sideId);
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
            if (!sameJson(mapOf(stdOf(orbat.getMetadata()).get("misc")), mapOf(stdOf(metadata).get("misc")))) {
                metadata = miscCatalogues.validateMetadata(sideId, metadata);
            }
            validateArsenalServices(metadata);
            if (!sameJson(mapOf(stdOf(orbat.getMetadata()).get("arsenal")), mapOf(stdOf(metadata).get("arsenal")))) {
                airWeapons.validateMetadata(sideId, metadata);
            }
            if (!sameJson(mapOf(stdOf(orbat.getMetadata()).get("land")), mapOf(stdOf(metadata).get("land")))) {
                landResources.validateLandBook(metadata);
            }
            requireMetadataPermissions(orbat.getMetadata(), metadata);
        }
        if (treeChanged) {
            landResources.validateNodes(orbatJson, metadata != null ? metadata : orbat.getMetadata());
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

    public record ChangeResult(Long id, Long sideId, Long version, List<Map<String, Object>> changedNodes,
            List<String> removedIds, Map<String, Object> metadata) {
    }

    /**
     * Applies only the changed nodes. When the supplied version is older, a change is rejected
     * only if one of its nodes was changed by someone else.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public ChangeResult applyChanges(Long sideId, Long version, List<Map<String, Object>> changes,
            boolean airProvided, Object air, Object baseAir) {
        boolean nodesChanged = changes != null && !changes.isEmpty();
        if (nodesChanged) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
        if (airProvided) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_AIR);
        }
        if (!nodesChanged && !airProvided) {
            throw new BadRequestException("Provide changes or air allotments.");
        }
        side(sideId);
        access.requireSideScope(sideId);
        StandardOrbat orbat = orbats.lockBySideId(sideId)
                .orElseThrow(() -> new NotFoundException("The side has no standard ORBAT yet."));
        if (version == null) {
            throw new BadRequestException("version is required.");
        }
        boolean versionMatches = Objects.equals(orbat.getVersion(), version);
        OrbatChanges.Result applied = OrbatChanges.apply(orbat.getOrbatJson(), changes, versionMatches);

        Map<String, Object> metadata = orbat.getMetadata();
        boolean airChanged = false;
        if (airProvided) {
            Map<String, Object> next = new LinkedHashMap<>(metadata == null ? Map.of() : metadata);
            Map<String, Object> std = new LinkedHashMap<>();
            if (next.get("std") instanceof Map<?, ?> current) {
                std.putAll((Map<String, Object>) current);
            }
            Object storedAir = std.get("air");
            if (!versionMatches && baseAir != null && !Objects.equals(storedAir, baseAir) && !Objects.equals(storedAir, air)) {
                throw new ConflictException("The air allotments were changed by someone else. Reload and try again.");
            }
            airChanged = !Objects.equals(storedAir, air);
            std.put("air", air);
            next.put("std", std);
            metadata = next;
        }

        if (nodesChanged) {
            List<Map<String, Object>> validated = support.validate(applied.orbatJson());
            landResources.validateNodes(applied.orbatJson(), metadata);
            syncSideName(sideId, validated);
            orbat.setOrbatJson(applied.orbatJson());
        }
        if (airProvided) {
            orbat.setMetadata(metadata);
        }
        if (!nodesChanged && !airChanged) {
            return new ChangeResult(orbat.getId(), sideId, orbat.getVersion(), List.of(), List.of(), orbat.getMetadata());
        }
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        StandardOrbat saved = orbats.saveAndFlush(orbat);
        audit.record("UPDATE", "StandardOrbat", saved.getId(), "Standard ORBAT changes saved for side " + sideId,
                Map.of("sideId", sideId, "changedNodes", applied.changedNodes().size(), "version", saved.getVersion()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", saved.getName());
        details.put("partial", true);
        details.put("changedNodes", applied.changedNodes());
        details.put("removedIds", applied.removedIds());
        if (airProvided) {
            details.put("airChanged", true);
            details.put("air", air);
        }
        realtime.emit(RealtimeEventTypes.STANDARD_ORBAT_UPDATED, "StandardOrbat", saved.getId(), null, sideId,
                saved.getVersion(), "Standard ORBAT for this side was updated.", details,
                Audience.standardOrbat(sideId));
        return new ChangeResult(saved.getId(), sideId, saved.getVersion(), applied.changedNodes(),
                applied.removedIds(), saved.getMetadata());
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
        java.util.LinkedHashSet<Long> serviceIds = new java.util.LinkedHashSet<>();
        collectServiceIds(oldWeapons, serviceIds);
        collectServiceIds(newWeapons, serviceIds);
        Map<Long, String> labels = forceServices.labelsById();
        for (Long serviceId : serviceIds) {
            List<Map<String, Object>> oldSvc = weaponsForServiceId(oldWeapons, serviceId);
            List<Map<String, Object>> newSvc = weaponsForServiceId(newWeapons, serviceId);
            if (!sameJson(oldSvc, newSvc)) {
                access.requireFunctionality(ForceServiceLookup.permissionForLabel(labels.get(serviceId)));
            }
        }
        if (!sameJson(weaponsMissingService(oldWeapons), weaponsMissingService(newWeapons))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
        // Legacy categories blob (should be empty now) — treat as tree permission if present and changed.
        if (!sameJson(oldArsenal.get("categories"), newArsenal.get("categories"))) {
            access.requireFunctionality(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        }
    }

    private void validateArsenalServices(Map<String, Object> metadata) {
        Map<String, Object> arsenal = mapOf(stdOf(metadata).get("arsenal"));
        if (arsenal.isEmpty()) {
            return;
        }
        Set<Long> known = forceServices.knownIds();
        Set<Long> active = forceServices.activeIds();
        for (Map<String, Object> row : listOfMaps(arsenal.get("weapons"))) {
            Long id = ForceServiceLookup.asId(row.get("service"));
            if (id == null || !known.contains(id)) {
                throw new BadRequestException("Each arsenal weapon needs a Force service.");
            }
            if (!active.contains(id)) {
                throw new BadRequestException("Each arsenal weapon needs an active Force service.");
            }
        }
    }

    private static void collectServiceIds(List<Map<String, Object>> weapons, java.util.Set<Long> ids) {
        for (Map<String, Object> row : weapons) {
            Long id = ForceServiceLookup.asId(row.get("service"));
            if (id != null) {
                ids.add(id);
            }
        }
    }

    private static List<Map<String, Object>> weaponsForServiceId(List<Map<String, Object>> weapons, Long serviceId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : weapons) {
            if (serviceId.equals(ForceServiceLookup.asId(row.get("service")))) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static List<Map<String, Object>> weaponsMissingService(List<Map<String, Object>> weapons) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : weapons) {
            if (ForceServiceLookup.asId(row.get("service")) == null) {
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
