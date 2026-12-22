package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;

/** Applies a list of node changes to a stored ORBAT tree and reports which nodes changed. */
public final class OrbatChanges {

    private static final Set<String> DERIVED = Set.of(
            "landResources", "potential", "forcePotential",
            "rollup_a_vehicles", "rollup_b_vehicles", "rollup_other_vehicles");

    private OrbatChanges() {
    }

    public record Result(Map<String, Object> orbatJson, List<Map<String, Object>> changedNodes, List<String> removedIds) {
    }

    @SuppressWarnings("unchecked")
    public static Result apply(Map<String, Object> stored, List<Map<String, Object>> changes, boolean versionMatches) {
        Map<String, Object> document = new LinkedHashMap<>(stored == null ? Map.of() : stored);
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (Map<String, Object> node : OrbatSupport.nodesOf(stored)) {
            nodes.add(new LinkedHashMap<>(node));
        }
        Map<String, Map<String, Object>> before = index(nodes);
        Set<String> touched = new LinkedHashSet<>();
        Set<String> removed = new LinkedHashSet<>();

        for (Map<String, Object> change : changes == null ? List.<Map<String, Object>>of() : changes) {
            if (change == null) {
                throw new BadRequestException("Each change must be an object.");
            }
            String op = String.valueOf(change.get("op"));
            switch (op) {
                case "upsert" -> {
                    if (!(change.get("node") instanceof Map<?, ?> raw)) {
                        throw new BadRequestException("An upsert change needs a node.");
                    }
                    Map<String, Object> node = new LinkedHashMap<>((Map<String, Object>) raw);
                    String id = idOf(node.get("id"));
                    Map<String, Object> current = find(nodes, id);
                    if (!versionMatches) {
                        if (current == null) {
                            if (change.get("baseNode") instanceof Map<?, ?>) {
                                throw conflict(id);
                            }
                        } else {
                            checkBase(id, current, change.get("baseNode"));
                        }
                    }
                    if (current == null) {
                        nodes.add(node);
                    } else {
                        int at = nodes.indexOf(current);
                        nodes.set(at, node);
                    }
                    touched.add(id);
                }
                case "move" -> {
                    String id = idOf(change.get("id"));
                    Map<String, Object> current = find(nodes, id);
                    if (current == null) {
                        throw new BadRequestException("Node " + id + " does not exist.");
                    }
                    if (!versionMatches) {
                        checkBase(id, current, change.get("baseNode"));
                    }
                    Object parentId = change.get("parentId");
                    if (parentId == null || String.valueOf(parentId).isBlank()) {
                        throw new BadRequestException("A move needs a parentId.");
                    }
                    Map<String, Object> moved = new LinkedHashMap<>(current);
                    moved.put("parentId", String.valueOf(parentId));
                    nodes.set(nodes.indexOf(current), moved);
                    touched.add(id);
                    if (current.get("parentId") != null) {
                        touched.add(String.valueOf(current.get("parentId")));
                    }
                    touched.add(String.valueOf(parentId));
                }
                case "delete" -> {
                    String id = idOf(change.get("id"));
                    Map<String, Object> current = find(nodes, id);
                    if (current == null) {
                        if (!versionMatches) {
                            continue;
                        }
                        throw new BadRequestException("Node " + id + " does not exist.");
                    }
                    Set<String> subtree = subtree(nodes, id);
                    if (!versionMatches && change.get("baseNodes") instanceof List<?> bases) {
                        for (Object base : bases) {
                            if (base instanceof Map<?, ?> baseNode) {
                                String baseId = String.valueOf(baseNode.get("id"));
                                Map<String, Object> storedNode = find(nodes, baseId);
                                if (storedNode != null) {
                                    checkBase(baseId, storedNode, baseNode);
                                }
                            }
                        }
                    } else if (!versionMatches) {
                        checkBase(id, current, change.get("baseNode"));
                    }
                    if (current.get("parentId") != null) {
                        touched.add(String.valueOf(current.get("parentId")));
                    }
                    nodes.removeIf((node) -> subtree.contains(String.valueOf(node.get("id"))));
                    removed.addAll(subtree);
                }
                default -> throw new BadRequestException("Unknown change operation " + op + ".");
            }
        }

        Map<String, Map<String, Object>> after = index(nodes);
        Set<String> include = new LinkedHashSet<>();
        for (String id : touched) {
            if (!after.containsKey(id)) continue;
            include.add(id);
            String parent = parentOf(after.get(id));
            Set<String> seen = new HashSet<>();
            while (parent != null && after.containsKey(parent) && seen.add(parent)) {
                include.add(parent);
                parent = parentOf(after.get(parent));
            }
        }
        List<Map<String, Object>> changed = new ArrayList<>();
        for (String id : include) {
            Map<String, Object> node = after.get(id);
            Map<String, Object> old = before.get(id);
            if (old == null || !Objects.equals(old, node) || touched.contains(id) || ancestorChanged(id, touched, before)) {
                changed.add(node);
            }
        }
        removed.removeIf(after::containsKey);
        document.put("nodes", nodes);
        return new Result(document, changed, new ArrayList<>(removed));
    }

    private static boolean ancestorChanged(String id, Set<String> touched, Map<String, Map<String, Object>> before) {
        for (String changed : touched) {
            String parent = parentOf(before.get(changed));
            Set<String> seen = new HashSet<>();
            while (parent != null && seen.add(parent)) {
                if (parent.equals(id)) return true;
                parent = parentOf(before.get(parent));
            }
        }
        return false;
    }

    private static void checkBase(String id, Map<String, Object> current, Object base) {
        if (!(base instanceof Map<?, ?> baseNode)) {
            return;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> expected = (Map<String, Object>) baseNode;
        Set<String> keys = new HashSet<>();
        keys.addAll(current.keySet());
        keys.addAll(expected.keySet());
        for (String key : keys) {
            boolean currentHas = current.containsKey(key);
            boolean expectedHas = expected.containsKey(key);
            if (DERIVED.contains(key) && (!currentHas || !expectedHas || current.get(key) == null || expected.get(key) == null)) {
                continue;
            }
            if (!sameValue(current.get(key), expected.get(key))) {
                throw conflict(id);
            }
        }
    }

    private static boolean sameValue(Object left, Object right) {
        if (left instanceof Number a && right instanceof Number b) {
            return Double.compare(a.doubleValue(), b.doubleValue()) == 0;
        }
        if (left instanceof Map<?, ?> a && right instanceof Map<?, ?> b) {
            Set<Object> keys = new HashSet<>();
            keys.addAll(a.keySet());
            keys.addAll(b.keySet());
            for (Object key : keys) {
                if (!sameValue(a.get(key), b.get(key))) return false;
            }
            return true;
        }
        if (left instanceof List<?> a && right instanceof List<?> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!sameValue(a.get(i), b.get(i))) return false;
            }
            return true;
        }
        return Objects.equals(left, right);
    }

    private static ConflictException conflict(String id) {
        return new ConflictException("Node " + id + " was changed by someone else. Reload and try again.");
    }

    private static String idOf(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            throw new BadRequestException("A change needs a node id.");
        }
        return String.valueOf(value);
    }

    private static Map<String, Object> find(List<Map<String, Object>> nodes, String id) {
        for (Map<String, Object> node : nodes) {
            if (id.equals(String.valueOf(node.get("id")))) return node;
        }
        return null;
    }

    private static Map<String, Map<String, Object>> index(Collection<Map<String, Object>> nodes) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> node : nodes) {
            byId.put(String.valueOf(node.get("id")), node);
        }
        return byId;
    }

    private static String parentOf(Map<String, Object> node) {
        if (node == null || node.get("parentId") == null) return null;
        return String.valueOf(node.get("parentId"));
    }

    private static Set<String> subtree(List<Map<String, Object>> nodes, String id) {
        Set<String> found = new LinkedHashSet<>();
        found.add(id);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map<String, Object> node : nodes) {
                String parent = parentOf(node);
                String nodeId = String.valueOf(node.get("id"));
                if (parent != null && found.contains(parent) && found.add(nodeId)) {
                    grew = true;
                }
            }
        }
        return found;
    }
}
