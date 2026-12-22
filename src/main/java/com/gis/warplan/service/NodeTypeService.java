package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.PlayingOrbat;
import com.gis.warplan.domain.Side;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.UnitLevelTypeRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.NotFoundException;

@Service
public class NodeTypeService {

    private static final Logger log = LogManager.getLogger(NodeTypeService.class);

    public static final String CODE_SIDE = "SIDE";
    public static final String CODE_ALLIANCE = "ALLIANCE";
    private static final Set<String> PROTECTED = Set.of(CODE_SIDE, CODE_ALLIANCE);
    private static final int MAX_CSV_BYTES = 2_000_000;
    private static final Pattern CODE_SLUG = Pattern.compile("[^A-Z0-9]+");

    private final NodeTypeRepository nodeTypes;
    private final StandardOrbatRepository standardOrbats;
    private final PlayingOrbatRepository playingOrbats;
    private final AppUserRepository users;
    private final SideRepository sides;
    private final UnitLevelTypeRepository unitLevels;
    private final UnitLevelTypeService unitLevelTypes;
    private final ForceServiceLookup forceServices;
    private final OrbatSupport orbat;
    private final IconService icons;
    private final AccessService access;
    private final AuditService audit;
    private final ActivationService activation;
    private final ObjectMapper json;

    public NodeTypeService(NodeTypeRepository nodeTypes, StandardOrbatRepository standardOrbats,
            PlayingOrbatRepository playingOrbats, AppUserRepository users, SideRepository sides,
            UnitLevelTypeRepository unitLevels, UnitLevelTypeService unitLevelTypes, ForceServiceLookup forceServices,
            OrbatSupport orbat, IconService icons, AccessService access, AuditService audit, ActivationService activation,
            ObjectMapper json) {
        this.nodeTypes = nodeTypes;
        this.standardOrbats = standardOrbats;
        this.playingOrbats = playingOrbats;
        this.users = users;
        this.sides = sides;
        this.unitLevels = unitLevels;
        this.unitLevelTypes = unitLevelTypes;
        this.forceServices = forceServices;
        this.orbat = orbat;
        this.icons = icons;
        this.access = access;
        this.audit = audit;
        this.activation = activation;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public List<NodeType> list() {
        return nodeTypes.findAll(Sort.by(Sort.Order.asc("name").ignoreCase()));
    }

    @Transactional(readOnly = true)
    public NodeType get(Long id) {
        return nodeTypes.findById(id).orElseThrow(() -> new NotFoundException("Node type not found."));
    }

    @Transactional
    public NodeType create(String code, String name, String description, String iconPath,
            Map<String, Object> properties) {
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            throw new BadRequestException("Enter a name.", Map.of("name", "Enter a name."));
        }
        String normalized = code == null || code.isBlank() ? allocateCode(trimmedName) : code.trim().toUpperCase(Locale.ROOT);
        if (nodeTypes.findByCode(normalized).isPresent()) {
            throw new ConflictException("A node type with this code already exists.");
        }
        Map<String, Object> incoming = preserveFields(properties, null);
        Map<String, Object> stored = normalize(incoming, normalized, null);
        checkIcon(iconPath);
        NodeType type = new NodeType();
        type.setCode(normalized);
        type.setName(trimmedName);
        type.setDescription(blankToNull(description));
        type.setIconPath(blankToNull(iconPath));
        type.setProperties(stored);
        access.currentPrincipal().ifPresent(principal -> type.setCreatedBy(principal.userId()));
        NodeType saved = nodeTypes.save(type);
        log.info("node_type.created id={} code={}", saved.getId(), saved.getCode());
        audit.record("CREATE", "NodeType", saved.getId(), "Node type " + saved.getCode() + " created", Map.of());
        return saved;
    }

    @Transactional
    public NodeType update(Long id, String code, String name, String description, String iconPath,
            Map<String, Object> properties) {
        NodeType type = get(id);
        // Codes are stable system keys: never rename on update (auto-generated or legacy).
        String normalized = type.getCode();
        if (code != null && !code.isBlank() && !code.trim().equalsIgnoreCase(normalized)
                && PROTECTED.contains(normalized)) {
            throw new ConflictException(normalized + " cannot be renamed. ORBAT roots use this code.");
        }
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            throw new BadRequestException("Enter a name.", Map.of("name", "Enter a name."));
        }
        Map<String, Object> incoming = preserveFields(properties, type.getProperties());
        Map<String, Object> stored = normalize(incoming, normalized, id);
        if (placementChanged(type.getProperties(), stored)) {
            assertPlacementAllowsExistingUsages(id, stored);
        }
        checkIcon(iconPath);
        type.setName(trimmedName);
        type.setDescription(blankToNull(description));
        type.setIconPath(blankToNull(iconPath));
        type.setProperties(stored);
        access.currentPrincipal().ifPresent(principal -> type.setUpdatedBy(principal.userId()));
        NodeType saved = nodeTypes.save(type);
        log.info("node_type.updated id={} code={}", saved.getId(), saved.getCode());
        audit.record("UPDATE", "NodeType", saved.getId(), "Node type " + saved.getCode() + " updated", Map.of());
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        delete(id, false);
    }

    private void delete(Long id, boolean dropParentLinks) {
        NodeType type = get(id);
        if (PROTECTED.contains(type.getCode())) {
            throw new ConflictException(type.getCode() + " cannot be deleted. ORBAT roots use this code.");
        }
        if (dropParentLinks) {
            dropParentCode(type.getCode(), id);
        }
        detachType(id);
        nodeTypes.delete(type);
        log.info("node_type.deleted id={} code={}", id, type.getCode());
        audit.record("DELETE", "NodeType", id, "Node type " + type.getCode() + " deleted", Map.of());
    }

    /**
     * Removes every ORBAT node of this type. Children keep their other fields and sit under the nearest
     * remaining ancestor. Users seated on a removed node lose that seat (the account stays).
     */
    private void detachType(Long typeId) {
        Set<String> removed = new HashSet<>();
        for (StandardOrbat orbat : standardOrbats.findAll()) {
            Set<String> gone = stripType(orbat.getOrbatJson(), typeId);
            if (!gone.isEmpty()) {
                standardOrbats.save(orbat);
                removed.addAll(gone);
            }
        }
        for (PlayingOrbat orbat : playingOrbats.findAll()) {
            Set<String> gone = stripType(orbat.getOrbatJson(), typeId);
            if (!gone.isEmpty()) {
                playingOrbats.save(orbat);
                removed.addAll(gone);
            }
        }
        if (removed.isEmpty()) {
            return;
        }
        for (AppUser user : users.findAll()) {
            boolean changed = false;
            if (user.getStandardNodeId() != null && removed.contains(user.getStandardNodeId())) {
                user.setStandardOrbatId(null);
                user.setStandardNodeId(null);
                changed = true;
            }
            if (user.getPlayingNodeId() != null && removed.contains(user.getPlayingNodeId())) {
                user.setPlayingOrbatId(null);
                user.setPlayingNodeId(null);
                changed = true;
            }
            if (changed) {
                users.save(user);
            }
        }
        activation.reconcile();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> stripType(Map<String, Object> orbatJson, Long typeId) {
        Set<String> drop = new HashSet<>();
        if (orbatJson == null) {
            return drop;
        }
        List<Map<String, Object>> nodes = OrbatSupport.nodesOf(orbatJson);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> node : nodes) {
            Object id = node.get("id");
            if (id instanceof String text && !text.isBlank()) {
                byId.put(text, node);
            }
            if (typeId.equals(OrbatSupport.asLong(node.get("nodeTypeId"))) && id instanceof String text) {
                drop.add(text);
            }
        }
        if (drop.isEmpty()) {
            return drop;
        }
        List<Map<String, Object>> kept = new ArrayList<>();
        for (Map<String, Object> node : nodes) {
            Object id = node.get("id");
            if (id instanceof String text && drop.contains(text)) {
                continue;
            }
            Object parent = node.get("parentId");
            while (parent instanceof String parentId && drop.contains(parentId)) {
                Map<String, Object> missing = byId.get(parentId);
                parent = missing == null ? null : missing.get("parentId");
            }
            node.put("parentId", parent);
            kept.add(node);
        }
        orbatJson.put("nodes", kept);
        return drop;
    }

    private Set<String> knownCodes(Long exceptId) {
        Set<String> codes = new HashSet<>();
        for (NodeType type : nodeTypes.findAll()) {
            if (exceptId != null && exceptId.equals(type.getId())) {
                continue;
            }
            if (type.getCode() != null) {
                codes.add(type.getCode().toUpperCase(Locale.ROOT));
            }
        }
        return codes;
    }

    private void dropParentCode(String code, Long exceptId) {
        for (NodeType other : nodeTypes.findAll()) {
            if (other.getId().equals(exceptId)) {
                continue;
            }
            Map<String, Object> properties = other.getProperties();
            if (properties == null || !(properties.get("parents") instanceof List<?> parents)) {
                continue;
            }
            List<String> next = new ArrayList<>();
            boolean hit = false;
            for (Object item : parents) {
                String parent = String.valueOf(item).trim().toUpperCase(Locale.ROOT);
                if (parent.equals(code)) {
                    hit = true;
                    continue;
                }
                if (!parent.isEmpty() && !next.contains(parent)) {
                    next.add(parent);
                }
            }
            if (!hit) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(properties);
            if (next.isEmpty()) {
                copy.remove("parents");
            } else {
                copy.put("parents", next);
            }
            other.setProperties(copy);
            nodeTypes.save(other);
        }
    }

    private List<String> parentHolders(String code, Long exceptId) {
        List<String> names = new ArrayList<>();
        for (NodeType other : nodeTypes.findAll()) {
            if (other.getId().equals(exceptId)) {
                continue;
            }
            Map<String, Object> properties = other.getProperties();
            if (properties != null && properties.get("parents") instanceof List<?> parents
                    && parents.stream().anyMatch(item -> code.equalsIgnoreCase(String.valueOf(item)))) {
                names.add(other.getName());
            }
        }
        return names;
    }

    private static String holderMessage(List<String> holders) {
        if (holders.size() == 1) {
            return holders.get(0) + " still lists this type as an allowed parent. Edit that node type first.";
        }
        return String.join(", ", holders) + " still list this type as an allowed parent. Edit those node types first.";
    }

    @Transactional(readOnly = true)
    public String exportCsv() {
        List<NodeType> rows = new ArrayList<>(nodeTypes.findAll());
        rows.sort((left, right) -> String.valueOf(left.getName()).compareToIgnoreCase(String.valueOf(right.getName())));
        return NodeTypeCsv.write(rows, json, sideNamesById(), forceServices.labelsById(), levelNamesById());
    }

    /**
     * Adds missing codes and updates codes that are already stored. Types absent from the file stay
     * unless {@code replace} is true; then extras are deleted after ORBAT nodes of those types (and
     * seats on those nodes) are removed. SIDE and ALLIANCE are never deleted.
     */
    @Transactional
    public ImportResult importCsv(byte[] bytes) {
        return importCsv(bytes, false);
    }

    @Transactional
    public ImportResult importCsv(byte[] bytes, boolean replace) {
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("The CSV file is empty.", Map.of("file", "Choose a CSV file."));
        }
        if (bytes.length > MAX_CSV_BYTES) {
            throw new BadRequestException("The CSV file is too large.", Map.of("file", "The file must be 2 MB or smaller."));
        }
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(text, knownCodes(null), csvLookups(), json);
        int created = 0;
        int updated = 0;
        Long actor = access.currentPrincipal().map(principal -> principal.userId()).orElse(null);
        for (NodeTypeCsv.Row row : rows) {
            assertLevelScope(row.properties());
            NodeType type = nodeTypes.findByCode(row.code()).orElse(null);
            if (type == null) {
                type = new NodeType();
                type.setCode(row.code());
                type.setCreatedBy(actor);
                created++;
            } else {
                if (placementChanged(type.getProperties(), row.properties())) {
                    assertPlacementAllowsExistingUsages(type.getId(), row.properties());
                }
                type.setUpdatedBy(actor);
                updated++;
            }
            type.setName(row.name());
            type.setDescription(row.description());
            type.setIconPath(row.iconPath());
            Map<String, Object> imported = new LinkedHashMap<>(row.properties());
            if (!row.landUnitResourcesSpecified() && type.getProperties() != null
                    && type.getProperties().containsKey(NodeTypeRules.LAND_UNIT_RESOURCES)) {
                imported.put(NodeTypeRules.LAND_UNIT_RESOURCES,
                        type.getProperties().get(NodeTypeRules.LAND_UNIT_RESOURCES));
            }
            type.setProperties(imported);
            nodeTypes.save(type);
        }
        int deleted = 0;
        if (replace) {
            Set<String> keep = new HashSet<>();
            for (NodeTypeCsv.Row row : rows) {
                keep.add(row.code());
            }
            List<NodeType> extras = new ArrayList<>();
            for (NodeType type : nodeTypes.findAll()) {
                if (!keep.contains(type.getCode()) && !PROTECTED.contains(type.getCode())) {
                    extras.add(type);
                }
            }
            for (NodeType extra : extras) {
                delete(extra.getId(), true);
                deleted++;
            }
        }
        log.info("node_type.imported created={} updated={} deleted={}", created, updated, deleted);
        audit.record("IMPORT", "NodeType", null, "Node types imported",
                Map.of("created", created, "updated", updated, "deleted", deleted, "replace", replace));
        return new ImportResult(created, updated, deleted);
    }

    public record ImportResult(int created, int updated, int deleted) {
    }

    private Map<String, Object> normalize(Map<String, Object> incoming, String ownCode, Long exceptId) {
        Map<String, Object> stored = NodeTypeRules.normalize(incoming, ownCode, knownCodes(exceptId), knownSideIds(),
                forceServices.knownIds(), forceServices.activeIds(), knownLevelIds(), true);
        assertLevelScope(stored);
        return stored;
    }

    /** The chosen level must overlap the node type sides and Force services. Empty scope means all. */
    private void assertLevelScope(Map<String, Object> properties) {
        Long levelId = NodeTypeRules.levelOf(properties);
        if (levelId == null) {
            return;
        }
        UnitLevelType level = unitLevels.findById(levelId).orElse(null);
        if (level == null) {
            return;
        }
        if (!unitLevelTypes.fitsScope(level, NodeTypeRules.sidesOf(properties), NodeTypeRules.servicesOf(properties))) {
            throw new BadRequestException("The node type properties are not valid.",
                    Map.of("properties.level", "Choose a Level that matches this side and Force service."));
        }
    }

    private static boolean placementChanged(Map<String, Object> previous, Map<String, Object> next) {
        if (previous == null) {
            return true;
        }
        return !java.util.Objects.equals(Boolean.TRUE.equals(previous.get("root")), Boolean.TRUE.equals(next.get("root")))
                || !java.util.Objects.equals(NodeTypeRules.levelOf(previous), NodeTypeRules.levelOf(next))
                || NodeTypeRules.scopeNarrowed(previous, next)
                || !NodeTypeRules.sidesOf(previous).equals(NodeTypeRules.sidesOf(next))
                || !NodeTypeRules.servicesOf(previous).equals(NodeTypeRules.servicesOf(next));
    }

    private void assertPlacementAllowsExistingUsages(Long typeId, Map<String, Object> nextProperties) {
        Map<Long, NodeType> typeById = orbat.typesById();
        NodeType current = typeById.get(typeId);
        if (current == null) {
            return;
        }
        NodeType overlay = new NodeType();
        overlay.setId(current.getId());
        overlay.setCode(current.getCode());
        overlay.setName(current.getName());
        overlay.setProperties(nextProperties);
        typeById.put(typeId, overlay);
        Map<Long, UnitLevelType> levels = orbat.levelsById();
        boolean servicesChanged = !NodeTypeRules.servicesOf(current.getProperties()).equals(NodeTypeRules.servicesOf(nextProperties));
        for (StandardOrbat row : standardOrbats.findAll()) {
            orbat.recheck(row.getOrbatJson(), typeById, levels, typeId, servicesChanged);
        }
        for (PlayingOrbat row : playingOrbats.findAll()) {
            orbat.recheck(row.getOrbatJson(), typeById, levels, typeId, servicesChanged);
        }
    }

    /** Keeps stored attributes when the admin UI no longer edits them. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> preserveFields(Map<String, Object> incoming, Map<String, Object> previous) {
        Map<String, Object> copy = incoming == null ? new LinkedHashMap<>() : new LinkedHashMap<>(incoming);
        if (!copy.containsKey(NodeTypeRules.LAND_UNIT_RESOURCES) && previous != null
                && previous.containsKey(NodeTypeRules.LAND_UNIT_RESOURCES)) {
            copy.put(NodeTypeRules.LAND_UNIT_RESOURCES, previous.get(NodeTypeRules.LAND_UNIT_RESOURCES));
        }
        if (copy.containsKey("fields")) {
            return copy;
        }
        if (previous != null && previous.get("fields") instanceof List<?> fields) {
            copy.put("fields", fields);
        } else {
            copy.put("fields", List.of());
        }
        return copy;
    }

    private String allocateCode(String name) {
        String base = CODE_SLUG.matcher(name.trim().toUpperCase(Locale.ROOT)).replaceAll("_");
        base = base.replaceAll("^_+|_+$", "");
        if (base.isEmpty()) {
            base = "TYPE";
        }
        if (base.length() > 50) {
            base = base.substring(0, 50).replaceAll("_+$", "");
        }
        if (!Character.isLetter(base.charAt(0))) {
            base = "T_" + base;
        }
        String candidate = base;
        int suffix = 2;
        while (nodeTypes.findByCode(candidate).isPresent()) {
            String next = base + "_" + suffix;
            if (next.length() > 60) {
                next = base.substring(0, Math.max(1, 60 - ("_" + suffix).length())) + "_" + suffix;
            }
            candidate = next;
            suffix++;
        }
        return candidate;
    }

    private Set<Long> knownSideIds() {
        Set<Long> ids = new HashSet<>();
        for (Side side : sides.findByKind(SideService.KIND_SIDE)) {
            ids.add(side.getId());
        }
        return ids;
    }

    private Map<Long, String> sideNamesById() {
        Map<Long, String> names = new LinkedHashMap<>();
        for (Side side : sides.findByKind(SideService.KIND_SIDE)) {
            names.put(side.getId(), side.getName());
        }
        return names;
    }

    private Map<String, Long> sideIdsByName() {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (Side side : sides.findByKind(SideService.KIND_SIDE)) {
            ids.put(side.getName().trim().toLowerCase(Locale.ROOT), side.getId());
        }
        return ids;
    }

    private Set<Long> knownLevelIds() {
        Set<Long> ids = new HashSet<>();
        for (UnitLevelType row : unitLevels.findAll()) {
            ids.add(row.getId());
        }
        return ids;
    }

    private Map<Long, String> levelNamesById() {
        Map<Long, String> names = new LinkedHashMap<>();
        for (UnitLevelType row : unitLevels.findAll()) {
            names.put(row.getId(), row.getName());
        }
        return names;
    }

    private Map<String, Long> levelIdsByName() {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (UnitLevelType row : unitLevels.findAll()) {
            if (row.getName() != null) {
                ids.put(row.getName().trim().toLowerCase(Locale.ROOT), row.getId());
            }
        }
        return ids;
    }

    private NodeTypeCsv.Lookups csvLookups() {
        return new NodeTypeCsv.Lookups(sideIdsByName(), knownSideIds(), forceServices.activeIdsByLabel(),
                forceServices.knownIds(), forceServices.activeIds(), levelIdsByName(), knownLevelIds());
    }

    private void checkIcon(String iconPath) {
        if (iconPath != null && !iconPath.isBlank()) {
            try {
                icons.read(iconPath);
            } catch (RuntimeException ignored) {
                // A missing symbol must not block the node type. The UI shows a placeholder.
            }
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
