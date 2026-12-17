package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.web.BadRequestException;

/**
 * Shared ORBAT placement: depth 0 at the root, +1 per child, unit-level band,
 * side scope, and Force service overlap. Parent type codes are not used.
 */
public final class OrbatPlacement {

    private OrbatPlacement() {
    }

    public static int depthOf(Map<String, Object> node, Map<String, Map<String, Object>> byId) {
        int depth = 0;
        Set<String> seen = new LinkedHashSet<>();
        Object parent = node.get("parentId");
        String current = node.get("id") instanceof String id ? id : "";
        while (parent instanceof String parentId && !parentId.isBlank()) {
            if (!seen.add(current)) {
                break;
            }
            Map<String, Object> ancestor = byId.get(parentId);
            if (ancestor == null) {
                break;
            }
            depth++;
            current = parentId;
            parent = ancestor.get("parentId");
        }
        return depth;
    }

    public static boolean depthAllowed(int depth, boolean root, UnitLevelType level) {
        if (depth == 0) {
            return root;
        }
        if (level == null || level.getMinLevel() == null) {
            return false;
        }
        if (depth > level.getMinLevel()) {
            return false;
        }
        return level.getMaxLevel() == null || depth >= level.getMaxLevel();
    }

    public static String allowedDepths(boolean root, UnitLevelType level) {
        List<String> parts = new ArrayList<>();
        if (root) {
            parts.add("0");
        }
        if (level != null && level.getMinLevel() != null) {
            int floor = level.getMaxLevel() == null ? 1 : level.getMaxLevel();
            int ceiling = level.getMinLevel();
            if (floor <= ceiling) {
                if (floor == ceiling) {
                    parts.add(String.valueOf(floor));
                } else {
                    parts.add(floor + "–" + ceiling);
                }
            }
        }
        if (parts.isEmpty()) {
            return "none";
        }
        return String.join(", ", parts);
    }

    public static void check(Map<String, Object> node, NodeType type, Map<String, Object> properties,
            Map<String, Map<String, Object>> byId, Map<Long, NodeType> typeById, Map<Long, UnitLevelType> levels) {
        int depth = depthOf(node, byId);
        boolean root = Boolean.TRUE.equals(properties.get("root"));
        if (depth == 0 && !root) {
            throw new BadRequestException(type.getName() + " can sit at the root only when it is a Root Type.");
        }
        Long levelId = NodeTypeRules.levelOf(properties);
        UnitLevelType level = levelId == null ? null : levels.get(levelId);
        if (levelId == null || level == null) {
            throw new BadRequestException(type.getName() + " needs a Unit Level Type.");
        }
        if (!depthAllowed(depth, root, level)) {
            throw new BadRequestException(type.getName() + " can sit only at depth " + allowedDepths(root, level) + ".");
        }
        Long homeSide = OrbatSupport.asLong(node.get("homeSideId"));
        if (!NodeTypeRules.sideAllowed(properties, homeSide)) {
            throw new BadRequestException(type.getName() + " is not allowed for this side.");
        }
        Object parent = node.get("parentId");
        if (!(parent instanceof String parentId) || !byId.containsKey(parentId)) {
            return;
        }
        NodeType parentType = typeById.get(OrbatSupport.asLong(byId.get(parentId).get("nodeTypeId")));
        Map<String, Object> parentProps = parentType == null || parentType.getProperties() == null
                ? Map.of()
                : parentType.getProperties();
        if (!NodeTypeRules.servicesOverlap(properties, parentProps)) {
            throw new BadRequestException(type.getName() + " cannot sit under "
                    + (parentType == null ? "that node" : parentType.getName()) + " for this Force service.");
        }
    }
}
