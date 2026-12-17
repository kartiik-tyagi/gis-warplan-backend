package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.UnitLevelTypeRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;

/**
 * Structure rules for {@code orbatJson}: an object with a {@code nodes} array whose items carry
 * id, parentId, nodeTypeId, homeSideId and name (plus any extra fields, which are kept as sent).
 */
@Component
public class OrbatSupport {

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_FINALIZED = "finalized";
    /** Set on a playing node to keep that user out of this game after it is activated. */
    public static final String PARTICIPATION_HELD = "participationHeld";

    private static final int MAX_NODES = 50_000;
    private static final int MAX_ID = 120;
    private static final int MAX_NAME = 200;

    private final NodeTypeRepository nodeTypes;
    private final SideRepository sides;
    private final UnitLevelTypeRepository unitLevels;

    public OrbatSupport(NodeTypeRepository nodeTypes, SideRepository sides, UnitLevelTypeRepository unitLevels) {
        this.nodeTypes = nodeTypes;
        this.sides = sides;
        this.unitLevels = unitLevels;
    }

    /** Validates the document and returns its nodes. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> validate(Map<String, Object> orbatJson) {
        if (orbatJson == null) {
            throw new BadRequestException("orbatJson is required.");
        }
        Object raw = orbatJson.get("nodes");
        if (!(raw instanceof List<?> list)) {
            throw new BadRequestException("orbatJson.nodes must be an array.");
        }
        if (list.size() > MAX_NODES) {
            throw new BadRequestException("orbatJson.nodes has too many entries.");
        }
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        Set<Long> typeIds = new HashSet<>();
        Set<Long> sideIds = new HashSet<>();
        for (int index = 0; index < list.size(); index++) {
            if (!(list.get(index) instanceof Map<?, ?> item)) {
                throw new BadRequestException("Node " + index + " must be an object.");
            }
            Map<String, Object> node = (Map<String, Object>) item;
            String id = requiredText(node.get("id"), "Node " + index + " id", MAX_ID);
            requiredText(node.get("name"), "Node " + id + " name", MAX_NAME);
            if (byId.put(id, node) != null) {
                throw new BadRequestException("Duplicate node id " + id + ".");
            }
            Object parent = node.get("parentId");
            if (parent != null && (!(parent instanceof String text) || text.isBlank() || text.equals(id))) {
                throw new BadRequestException("Node " + id + " has an invalid parentId.");
            }
            Long typeId = asLong(node.get("nodeTypeId"));
            if (typeId == null) {
                throw new BadRequestException("Node " + id + " needs a node type.");
            }
            typeIds.add(typeId);
            Long homeSide = asLong(node.get("homeSideId"));
            if (homeSide == null) {
                throw new BadRequestException("Node " + id + " needs a numeric homeSideId.");
            }
            sideIds.add(homeSide);
        }
        for (Map.Entry<String, Map<String, Object>> entry : byId.entrySet()) {
            Object parent = entry.getValue().get("parentId");
            if (parent != null && !byId.containsKey(parent)) {
                throw new BadRequestException("Node " + entry.getKey() + " refers to unknown parent " + parent + ".");
            }
        }
        rejectCycles(byId);
        Map<Long, NodeType> typeById = new HashMap<>();
        for (NodeType type : nodeTypes.findAllById(typeIds)) {
            typeById.put(type.getId(), type);
        }
        if (typeById.size() != typeIds.size()) {
            throw new BadRequestException("One or more nodeTypeId values do not exist.");
        }
        if (sides.findAllById(sideIds).size() != sideIds.size()) {
            throw new BadRequestException("One or more homeSideId values do not exist.");
        }
        checkCatalogue(byId, typeById, levelsById());
        return new ArrayList<>(byId.values());
    }

    public Map<Long, NodeType> typesById() {
        Map<Long, NodeType> typeById = new HashMap<>();
        for (NodeType type : nodeTypes.findAll()) {
            typeById.put(type.getId(), type);
        }
        return typeById;
    }

    public Map<Long, UnitLevelType> levelsById() {
        Map<Long, UnitLevelType> levels = new HashMap<>();
        for (UnitLevelType row : unitLevels.findAll()) {
            levels.put(row.getId(), row);
        }
        return levels;
    }

    /** Rechecks stored trees after a catalogue change. Illegal placements become a conflict. */
    public void recheck(Map<String, Object> orbatJson, Map<Long, NodeType> typeById, Map<Long, UnitLevelType> levels) {
        recheck(orbatJson, typeById, levels, null, false);
    }

    /**
     * Rechecks nodes of one type. When {@code includeChildren} is true, children of those nodes are
     * checked too, so a Force service change on the parent type still blocks a stranded child.
     * Nodes of other types that already fail placement do not block this save.
     */
    public void recheck(Map<String, Object> orbatJson, Map<Long, NodeType> typeById, Map<Long, UnitLevelType> levels,
            Long typeId, boolean includeChildren) {
        List<Map<String, Object>> nodes = nodesOf(orbatJson);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> node : nodes) {
            Object id = node.get("id");
            if (id instanceof String text && !text.isBlank()) {
                byId.put(text, node);
            }
        }
        for (Map<String, Object> node : nodes) {
            if (typeId != null && !affected(node, typeId, includeChildren, byId)) {
                continue;
            }
            NodeType type = typeById.get(asLong(node.get("nodeTypeId")));
            if (type == null) {
                continue;
            }
            Map<String, Object> properties = type.getProperties() == null ? Map.of() : type.getProperties();
            try {
                OrbatPlacement.check(node, type, properties, byId, typeById, levels);
            } catch (BadRequestException exception) {
                throw new ConflictException(String.valueOf(node.get("name")) + ": " + exception.getMessage());
            }
        }
    }

    /** Rechecks nodes whose type uses this unit level. */
    public void recheckLevel(Map<String, Object> orbatJson, Map<Long, NodeType> typeById, Map<Long, UnitLevelType> levels,
            Long levelId) {
        List<Map<String, Object>> nodes = nodesOf(orbatJson);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> node : nodes) {
            Object id = node.get("id");
            if (id instanceof String text && !text.isBlank()) {
                byId.put(text, node);
            }
        }
        for (Map<String, Object> node : nodes) {
            NodeType type = typeById.get(asLong(node.get("nodeTypeId")));
            if (type == null || !levelId.equals(NodeTypeRules.levelOf(type.getProperties()))) {
                continue;
            }
            Map<String, Object> properties = type.getProperties() == null ? Map.of() : type.getProperties();
            try {
                OrbatPlacement.check(node, type, properties, byId, typeById, levels);
            } catch (BadRequestException exception) {
                throw new ConflictException(String.valueOf(node.get("name")) + ": " + exception.getMessage());
            }
        }
    }

    private static boolean affected(Map<String, Object> node, Long typeId, boolean includeChildren,
            Map<String, Map<String, Object>> byId) {
        if (typeId.equals(asLong(node.get("nodeTypeId")))) {
            return true;
        }
        if (!includeChildren) {
            return false;
        }
        Object parentId = node.get("parentId");
        if (!(parentId instanceof String parent) || parent.isBlank()) {
            return false;
        }
        Map<String, Object> parentNode = byId.get(parent);
        return parentNode != null && typeId.equals(asLong(parentNode.get("nodeTypeId")));
    }

    public Long idOf(String code) {
        return nodeTypes.findByCode(code).map(com.gis.warplan.domain.NodeType::getId).orElse(null);
    }

    private static void checkCatalogue(Map<String, Map<String, Object>> byId, Map<Long, NodeType> typeById,
            Map<Long, UnitLevelType> levels) {
        for (Map<String, Object> node : byId.values()) {
            NodeType type = typeById.get(asLong(node.get("nodeTypeId")));
            Map<String, Object> properties = type.getProperties() == null ? Map.of() : type.getProperties();
            OrbatPlacement.check(node, type, properties, byId, typeById, levels);
            checkFields(node, properties);
        }
    }

    private static void checkFields(Map<String, Object> node, Map<String, Object> properties) {
        if (!(properties.get("fields") instanceof List<?> fields)) {
            return;
        }
        for (Object item : fields) {
            if (!(item instanceof Map<?, ?> field)) {
                continue;
            }
            String key = String.valueOf(field.get("key"));
            Object value = node.get(key);
            boolean blank = value == null || (value instanceof String text && text.isBlank());
            if (blank) {
                if (Boolean.TRUE.equals(field.get("required"))) {
                    throw new BadRequestException("Node " + node.get("name") + " needs " + field.get("label") + ".");
                }
                continue;
            }
            if ("number".equals(field.get("type")) && !(value instanceof Number number && finite(number))) {
                throw new BadRequestException("Node " + node.get("name") + " needs a number for " + field.get("label") + ".");
            }
            if ("choice".equals(field.get("type")) && field.get("options") instanceof List<?> options
                    && options.stream().noneMatch(option -> String.valueOf(value).equals(String.valueOf(option)))) {
                throw new BadRequestException("Node " + node.get("name") + " has an unknown " + field.get("label") + ".");
            }
            if (value instanceof Number number && "latitude".equals(key)
                    && (number.doubleValue() < -90 || number.doubleValue() > 90)) {
                throw new BadRequestException("Node " + node.get("name") + " has a latitude outside -90 to 90.");
            }
            if (value instanceof Number number && "longitude".equals(key)
                    && (number.doubleValue() < -180 || number.doubleValue() > 180)) {
                throw new BadRequestException("Node " + node.get("name") + " has a longitude outside -180 to 180.");
            }
        }
    }

    private static boolean finite(Number number) {
        double value = number.doubleValue();
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    /** Lenient read of already stored nodes. */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> nodesOf(Map<String, Object> orbatJson) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        if (orbatJson != null && orbatJson.get("nodes") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    nodes.add((Map<String, Object>) map);
                }
            }
        }
        return nodes;
    }

    public static Map<String, Object> document(List<Map<String, Object>> nodes) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("nodes", new ArrayList<>(nodes));
        return document;
    }

    public static Map<String, Object> rootNode(String name, Long homeSideId, Long nodeTypeId) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", UUID.randomUUID().toString());
        node.put("parentId", null);
        node.put("nodeTypeId", nodeTypeId);
        node.put("homeSideId", homeSideId);
        node.put("name", name);
        return node;
    }

    /**
     * Copies nodes under fresh ids: every copy keeps its fields (including homeSideId), gains
     * sourceNodeId = original id, and has its parentId remapped. Roots are attached to {@code newRootParent}.
     */
    public static List<Map<String, Object>> replicate(List<Map<String, Object>> source, String newRootParent) {
        Map<String, String> ids = new HashMap<>();
        for (Map<String, Object> node : source) {
            ids.put(String.valueOf(node.get("id")), UUID.randomUUID().toString());
        }
        List<Map<String, Object>> copies = new ArrayList<>();
        for (Map<String, Object> node : source) {
            Map<String, Object> copy = new LinkedHashMap<>(node);
            String original = String.valueOf(node.get("id"));
            copy.put("id", ids.get(original));
            copy.put("sourceNodeId", original);
            Object parent = node.get("parentId");
            copy.put("parentId", parent == null ? newRootParent : ids.get(String.valueOf(parent)));
            copies.add(copy);
        }
        return copies;
    }

    public static Long asLong(Object value) {
        if (value instanceof Number number && number.doubleValue() == number.longValue()) {
            return number.longValue();
        }
        return null;
    }

    private static String requiredText(Object value, String label, int max) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new BadRequestException(label + " is required.");
        }
        if (text.length() > max) {
            throw new BadRequestException(label + " is too long.");
        }
        return text;
    }

    private static void rejectCycles(Map<String, Map<String, Object>> byId) {
        Set<String> safe = new HashSet<>();
        for (String start : byId.keySet()) {
            Set<String> path = new HashSet<>();
            String current = start;
            while (current != null && !safe.contains(current)) {
                if (!path.add(current)) {
                    throw new BadRequestException("The hierarchy contains a cycle at node " + current + ".");
                }
                Object parent = byId.get(current).get("parentId");
                current = parent == null ? null : String.valueOf(parent);
            }
            safe.addAll(path);
        }
    }
}
