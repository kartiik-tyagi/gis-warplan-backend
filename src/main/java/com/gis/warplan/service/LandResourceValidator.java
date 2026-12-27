package com.gis.warplan.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.web.BadRequestException;

/**
 * Validates land unit resources stored by node type and resources copied onto ORBAT nodes.
 * Distances are metres and speeds are metres per second. Display units are stored beside them.
 */
@Component
public class LandResourceValidator {

    private static final Set<String> DISTANCE_UNITS = Set.of("M", "KM", "MI", "NMI");
    private static final Set<String> SPEED_UNITS = Set.of("KMH", "MPS", "KNOT", "MACH");
    private static final List<String> NUMBERS = List.of(
            "detectionRangeM", "engagementRangeM", "speedDayMps", "speedNightMps",
            "frontageM", "depthM", "forcePotentialExtra", "totalVehicles", "totalMinusMc");
    private static final List<String> COUNTS = List.of(
            "officers", "jcos", "ors", "aVehicles", "bVehicles", "heavyMotorVehicles",
            "oneTonVehicles", "threeTonVehicles", "otherVehicles", "mcVehicles");
    private static final Map<String, Set<String>> UNITS = Map.of(
            "detectionRangeUnit", DISTANCE_UNITS,
            "engagementRangeUnit", DISTANCE_UNITS,
            "frontageUnit", DISTANCE_UNITS,
            "depthUnit", DISTANCE_UNITS,
            "speedDayUnit", SPEED_UNITS,
            "speedNightUnit", SPEED_UNITS);

    private final NodeTypeRepository nodeTypes;

    public LandResourceValidator(NodeTypeRepository nodeTypes) {
        this.nodeTypes = nodeTypes;
    }

    public void validateLandBook(Map<String, Object> metadata) {
        Map<String, Object> land = map(map(metadata == null ? null : metadata.get("std")).get("land"));
        Object raw = land.get("nodeTypeResources");
        if (raw == null) {
            return;
        }
        if (!(raw instanceof List<?> rows)) {
            throw new BadRequestException("Land unit resources must be a list.");
        }
        Set<Long> knownTypes = knownTypeIds();
        Set<String> weaponIds = weaponIds(metadata);
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < rows.size(); index++) {
            if (!(rows.get(index) instanceof Map<?, ?> row)) {
                throw new BadRequestException("Land unit resource " + (index + 1) + " must be an object.");
            }
            Long typeId = asLong(row.get("nodeTypeId"));
            if (typeId == null || !knownTypes.contains(typeId)) {
                throw new BadRequestException("Land unit resource " + (index + 1) + " needs an existing node type.");
            }
            if (!seen.add(String.valueOf(typeId))) {
                throw new BadRequestException("Duplicate unit resource for node type " + typeId + ".");
            }
            validateResources(row, "Land unit resource for node type " + typeId, weaponIds);
        }
    }

    public void validateNodesAgainstAllArsenals(Map<String, Object> orbatJson,
            List<Map<String, Object>> metadataList) {
        Map<String, Object> combined = new java.util.LinkedHashMap<>();
        List<Object> weapons = new java.util.ArrayList<>();
        for (Map<String, Object> metadata : metadataList) {
            Object rows = map(map(metadata == null ? null : metadata.get("std")).get("arsenal")).get("weapons");
            if (rows instanceof List<?> list) {
                weapons.addAll(list);
            }
        }
        combined.put("std", Map.of("arsenal", Map.of("weapons", weapons)));
        validateNodes(orbatJson, combined);
    }

    public void validateNodes(Map<String, Object> orbatJson, Map<String, Object> arsenalMetadata) {
        if (orbatJson == null || !(orbatJson.get("nodes") instanceof List<?> nodes)) {
            return;
        }
        Set<String> weaponIds = arsenalMetadata == null ? null : weaponIds(arsenalMetadata);
        for (Object item : nodes) {
            if (!(item instanceof Map<?, ?> node)) {
                continue;
            }
            Object resources = node.get("landResources");
            if (resources == null) {
                continue;
            }
            if (!(resources instanceof Map<?, ?> row)) {
                throw new BadRequestException("Resources on node " + node.get("name") + " must be an object.");
            }
            validateResources(row, "Resources on node " + node.get("name"), weaponIds);
        }
    }

    private void validateResources(Map<?, ?> row, String label, Set<String> weaponIds) {
        for (String key : NUMBERS) {
            Object value = row.get(key);
            if (value == null || (value instanceof String text && text.isBlank())) {
                continue;
            }
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0) {
                throw new BadRequestException(label + ": " + key + " must be zero or more.");
            }
        }
        for (String key : COUNTS) {
            Object value = row.get(key);
            if (value == null || (value instanceof String text && text.isBlank())) {
                continue;
            }
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0
                    || number.doubleValue() != Math.rint(number.doubleValue())) {
                throw new BadRequestException(label + ": " + key + " must be a whole number of zero or more.");
            }
        }
        double vehicles = count(row, "aVehicles") + count(row, "bVehicles") + count(row, "heavyMotorVehicles")
                + count(row, "oneTonVehicles") + count(row, "threeTonVehicles") + count(row, "otherVehicles")
                + count(row, "mcVehicles");
        double storedTotal = row.get("totalVehicles") instanceof Number number ? number.doubleValue() : vehicles;
        double minusMc = row.get("totalMinusMc") instanceof Number number
                ? number.doubleValue()
                : storedTotal - count(row, "mcVehicles");
        if (minusMc > storedTotal || minusMc > vehicles) {
            throw new BadRequestException(label + ": total minus MC cannot be greater than total vehicle.");
        }
        for (Map.Entry<String, Set<String>> entry : UNITS.entrySet()) {
            Object value = row.get(entry.getKey());
            if (value == null || String.valueOf(value).isBlank()) {
                continue;
            }
            if (!entry.getValue().contains(String.valueOf(value).trim().toUpperCase(Locale.ROOT))) {
                throw new BadRequestException(label + ": " + entry.getKey() + " is not a supported unit.");
            }
        }
        Object weapons = row.get("weapons");
        if (weapons == null) {
            return;
        }
        if (!(weapons instanceof List<?> list)) {
            throw new BadRequestException(label + ": weapons must be a list.");
        }
        Set<String> seen = new HashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> weapon) || weapon.get("weaponId") == null
                    || String.valueOf(weapon.get("weaponId")).isBlank()) {
                throw new BadRequestException(label + ": each weapon row needs a weapon.");
            }
            String weaponId = String.valueOf(weapon.get("weaponId"));
            if (!seen.add(weaponId)) {
                throw new BadRequestException(label + ": the same weapon cannot appear twice.");
            }
            Object quantity = weapon.get("quantity");
            if (!(quantity instanceof Number number) || number.doubleValue() < 1
                    || number.doubleValue() != Math.rint(number.doubleValue())) {
                throw new BadRequestException(label + ": weapon quantity must be a whole number of at least 1.");
            }
            if (weaponIds != null && !weaponIds.isEmpty() && !weaponIds.contains(weaponId)) {
                throw new BadRequestException(label + ": weapon is missing from the arsenal (id " + weaponId + ").");
            }
        }
    }

    private static double count(Map<?, ?> row, String key) {
        Object value = row.get(key);
        return value instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() > 0
                ? number.doubleValue()
                : 0;
    }

    private Set<Long> knownTypeIds() {
        Set<Long> ids = new HashSet<>();
        for (NodeType type : nodeTypes.findAll()) {
            ids.add(type.getId());
        }
        return ids;
    }

    private static Set<String> weaponIds(Map<String, Object> metadata) {
        Set<String> ids = new HashSet<>();
        Object weapons = map(map(metadata == null ? null : metadata.get("std")).get("arsenal")).get("weapons");
        if (weapons instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> weapon && weapon.get("id") != null) {
                    ids.add(String.valueOf(weapon.get("id")));
                }
            }
        }
        return ids;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> found ? (Map<String, Object>) found : Map.of();
    }

    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
