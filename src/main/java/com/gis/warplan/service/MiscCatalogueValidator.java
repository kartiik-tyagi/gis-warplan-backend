package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.gis.warplan.web.BadRequestException;

/**
 * Validates and cleans {@code metadata.std.misc} catalogue rows.
 * Range values for LRV / UAV / UCAV are metres. Speed is m/s. Payload is kg.
 */
@Service
public class MiscCatalogueValidator {

    private static final Set<String> SPEED_UNITS = Set.of("MPS", "KMH", "KNOT", "MACH");

    private final EnumCatalogService enums;

    public MiscCatalogueValidator(EnumCatalogService enums) {
        this.enums = enums;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> validateMetadata(Long sideId, Map<String, Object> metadata) {
        if (metadata == null) {
            return null;
        }
        Object stdRaw = metadata.get("std");
        if (!(stdRaw instanceof Map<?, ?> stdMap)) {
            return metadata;
        }
        Object miscRaw = stdMap.get("misc");
        if (miscRaw == null) {
            return metadata;
        }
        if (!(miscRaw instanceof Map<?, ?>)) {
            throw new BadRequestException("Miscellaneous catalogues must be an object.",
                    Map.of("misc", "Miscellaneous Catalogues Must Be An Object."));
        }
        Map<String, Object> misc = (Map<String, Object>) miscRaw;
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, Object> cleaned = new LinkedHashMap<>();
        cleaned.put("lrv", cleanLrv(sideId, listOfMaps(misc.get("lrv")), errors));
        cleaned.put("radars", cleanRadar(listOfMaps(misc.get("radars")), errors));
        cleaned.put("sagw", cleanSagw(listOfMaps(misc.get("sagw")), errors));
        cleaned.put("uav", cleanUav(listOfMaps(misc.get("uav")), errors));
        cleaned.put("ucav", cleanUcav(listOfMaps(misc.get("ucav")), errors));
        if (!errors.isEmpty()) {
            throw new BadRequestException("Fix The Highlighted Fields Before Saving.", errors);
        }
        Map<String, Object> next = new LinkedHashMap<>(metadata);
        Map<String, Object> std = new LinkedHashMap<>((Map<String, Object>) stdMap);
        std.put("misc", cleaned);
        next.put("std", std);
        return next;
    }

    private List<Map<String, Object>> cleanLrv(Long sideId, List<Map<String, Object>> rows, Map<String, String> errors) {
        List<Map<String, Object>> next = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String prefix = "lrv." + i + ".";
            Map<String, Object> cleaned = base(row, prefix, "LRV", names, errors);
            Long typeId = requiredId(row.get("typeId"), prefix + "typeId", "Flight Profile", errors);
            if (typeId != null && !enums.choiceUsable("lrv-type", typeId, sideId)) {
                errors.put(prefix + "typeId", "Flight Profile Is Not Available.");
            }
            Long explosiveTypeId = requiredId(row.get("explosiveTypeId"), prefix + "explosiveTypeId", "Explosive Type", errors);
            if (explosiveTypeId != null && !enums.choiceUsable("lrv-explosive-type", explosiveTypeId, sideId)) {
                errors.put(prefix + "explosiveTypeId", "Explosive Type Is Not Available.");
            }
            Long launchPlatformId = requiredId(row.get("launchPlatformId"), prefix + "launchPlatformId", "Launch Platform", errors);
            if (launchPlatformId != null && !enums.choiceUsable("launch-platform", launchPlatformId, sideId)) {
                errors.put(prefix + "launchPlatformId", "Launch Platform Is Not Available.");
            }
            cleaned.put("typeId", typeId);
            cleaned.put("explosiveTypeId", explosiveTypeId);
            cleaned.put("launchPlatformId", launchPlatformId);
            cleaned.put("rangeM", optionalNumber(row.get("rangeM"), prefix + "rangeM", "Range", 0d, null, errors));
            cleaned.put("payload", optionalNumber(row.get("payload"), prefix + "payload", "Payload", 0d, null, errors));
            cleaned.put("cepM", optionalNumber(row.get("cepM"), prefix + "cepM", "CEP", 0d, null, errors));
            putSpeed(cleaned, row, prefix, "speedMps", errors);
            cleaned.put("sskp", optionalNumber(row.get("sskp"), prefix + "sskp", "SSKP", 0d, 1d, errors));
            next.add(cleaned);
        }
        return next;
    }

    private List<Map<String, Object>> cleanRadar(List<Map<String, Object>> rows, Map<String, String> errors) {
        List<Map<String, Object>> next = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String prefix = "radars." + i + ".";
            Map<String, Object> cleaned = base(row, prefix, "Radar", names, errors);
            Long radarTypeId = requiredId(row.get("radarTypeId"), prefix + "radarTypeId", "Radar Type", errors);
            if (radarTypeId != null && !enums.choiceUsable("radar-type", radarTypeId, null)) {
                errors.put(prefix + "radarTypeId", "Radar Type Is Not Available.");
            }
            Long frequencyBandId = requiredId(row.get("frequencyBandId"), prefix + "frequencyBandId", "Frequency Band", errors);
            if (frequencyBandId != null && !enums.choiceUsable("radar-frequency-band", frequencyBandId, null)) {
                errors.put(prefix + "frequencyBandId", "Frequency Band Is Not Available.");
            }
            cleaned.put("radarTypeId", radarTypeId);
            cleaned.put("frequencyBandId", frequencyBandId);
            cleaned.put("elevationCoverageDeg", optionalNumber(row.get("elevationCoverageDeg"),
                    prefix + "elevationCoverageDeg", "Elevation Coverage", null, null, errors));
            cleaned.put("maxHeightM", optionalNumber(row.get("maxHeightM"), prefix + "maxHeightM", "Max Height", 0d, null, errors));
            cleaned.put("maxRangeM", optionalNumber(row.get("maxRangeM"), prefix + "maxRangeM", "Max Range", 0d, null, errors));
            cleaned.put("antennaHeightM", optionalNumber(row.get("antennaHeightM"), prefix + "antennaHeightM", "Antenna Height", 0d, null, errors));
            cleaned.put("recuperable", Boolean.TRUE.equals(row.get("recuperable")) || "true".equals(String.valueOf(row.get("recuperable"))));
            cleaned.put("mobile", Boolean.TRUE.equals(row.get("mobile")) || "true".equals(String.valueOf(row.get("mobile"))));
            next.add(cleaned);
        }
        return next;
    }

    private List<Map<String, Object>> cleanSagw(List<Map<String, Object>> rows, Map<String, String> errors) {
        List<Map<String, Object>> next = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String prefix = "sagw." + i + ".";
            Map<String, Object> cleaned = base(row, prefix, "SAGW", names, errors);
            cleaned.put("detectionRangeM", optionalNumber(row.get("detectionRangeM"), prefix + "detectionRangeM", "Detection Range", 0d, null, errors));
            cleaned.put("engageRangeM", optionalNumber(row.get("engageRangeM"), prefix + "engageRangeM", "Engagement Range", 0d, null, errors));
            cleaned.put("killRangeM", optionalNumber(row.get("killRangeM"), prefix + "killRangeM", "Kill Range", 0d, null, errors));
            cleaned.put("pkAbove3000", optionalNumber(row.get("pkAbove3000"), prefix + "pkAbove3000", "Kill Probability Above 3000 M", 0d, 1d, errors));
            cleaned.put("pk1000To3000", optionalNumber(row.get("pk1000To3000"), prefix + "pk1000To3000", "Kill Probability 1000-3000 M", 0d, 1d, errors));
            cleaned.put("pk300To1000", optionalNumber(row.get("pk300To1000"), prefix + "pk300To1000", "Kill Probability 300-1000 M", 0d, 1d, errors));
            cleaned.put("pkBelow300", optionalNumber(row.get("pkBelow300"), prefix + "pkBelow300", "Kill Probability Below 300 M", 0d, 1d, errors));
            cleaned.put("antennaHeightM", optionalNumber(row.get("antennaHeightM"), prefix + "antennaHeightM", "Antenna Height", 0d, null, errors));
            next.add(cleaned);
        }
        return next;
    }

    private List<Map<String, Object>> cleanUav(List<Map<String, Object>> rows, Map<String, String> errors) {
        List<Map<String, Object>> next = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String prefix = "uav." + i + ".";
            Map<String, Object> cleaned = base(row, prefix, "UAV", names, errors);
            Long typeId = requiredId(row.get("typeId"), prefix + "typeId", "UAV Type", errors);
            if (typeId != null && !enums.choiceUsable("uav-type", typeId, null)) {
                errors.put(prefix + "typeId", "UAV Type Is Not Available.");
            }
            cleaned.put("typeId", typeId);
            putSpeed(cleaned, row, prefix, "maxSpeedMps", errors);
            cleaned.put("rangeM", optionalNumber(row.get("rangeM"), prefix + "rangeM", "Range", 0d, null, errors));
            cleaned.put("enduranceHours", optionalNumber(row.get("enduranceHours"), prefix + "enduranceHours", "Endurance", 0d, null, errors));
            Double minAlt = optionalNumber(row.get("minAltitudeM"), prefix + "minAltitudeM", "Min Altitude", 0d, null, errors);
            Double maxAlt = optionalNumber(row.get("maxAltitudeM"), prefix + "maxAltitudeM", "Max Altitude", 0d, null, errors);
            if (minAlt != null && maxAlt != null && minAlt > maxAlt) {
                errors.put(prefix + "maxAltitudeM", "Max Altitude Must Be At Least Min Altitude.");
            }
            cleaned.put("minAltitudeM", minAlt);
            cleaned.put("maxAltitudeM", maxAlt);
            cleaned.put("sensorRangeM", optionalNumber(row.get("sensorRangeM"), prefix + "sensorRangeM", "Sensor Range", 0d, null, errors));
            next.add(cleaned);
        }
        return next;
    }

    private List<Map<String, Object>> cleanUcav(List<Map<String, Object>> rows, Map<String, String> errors) {
        List<Map<String, Object>> next = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String prefix = "ucav." + i + ".";
            Map<String, Object> cleaned = base(row, prefix, "UCAV", names, errors);
            Long typeId = requiredId(row.get("typeId"), prefix + "typeId", "UCAV Type", errors);
            if (typeId != null && !enums.choiceUsable("ucav-type", typeId, null)) {
                errors.put(prefix + "typeId", "UCAV Type Is Not Available.");
            }
            Long explosiveTypeId = requiredId(row.get("explosiveTypeId"), prefix + "explosiveTypeId", "Explosive Type", errors);
            if (explosiveTypeId != null && !enums.choiceUsable("lrv-explosive-type", explosiveTypeId, null)) {
                errors.put(prefix + "explosiveTypeId", "Explosive Type Is Not Available.");
            }
            cleaned.put("typeId", typeId);
            cleaned.put("explosiveTypeId", explosiveTypeId);
            putSpeed(cleaned, row, prefix, "maxSpeedMps", errors);
            cleaned.put("combatRangeM", optionalNumber(row.get("combatRangeM"), prefix + "combatRangeM", "Combat Range", 0d, null, errors));
            cleaned.put("enduranceHours", optionalNumber(row.get("enduranceHours"), prefix + "enduranceHours", "Endurance", 0d, null, errors));
            Double minAlt = optionalNumber(row.get("minAltitudeM"), prefix + "minAltitudeM", "Min Altitude", 0d, null, errors);
            Double maxAlt = optionalNumber(row.get("maxAltitudeM"), prefix + "maxAltitudeM", "Max Altitude", 0d, null, errors);
            if (minAlt != null && maxAlt != null && minAlt > maxAlt) {
                errors.put(prefix + "maxAltitudeM", "Max Altitude Must Be At Least Min Altitude.");
            }
            cleaned.put("minAltitudeM", minAlt);
            cleaned.put("maxAltitudeM", maxAlt);
            cleaned.put("payload", optionalNumber(row.get("payload"), prefix + "payload", "Payload", 0d, null, errors));
            cleaned.put("sensorRangeM", optionalNumber(row.get("sensorRangeM"), prefix + "sensorRangeM", "Sensor Range", 0d, null, errors));
            next.add(cleaned);
        }
        return next;
    }

    private Map<String, Object> base(Map<String, Object> row, String prefix, String label, Set<String> names,
            Map<String, String> errors) {
        Map<String, Object> cleaned = new LinkedHashMap<>();
        Object id = row.get("id");
        if (id == null || String.valueOf(id).isBlank()) {
            errors.put(prefix + "id", label + " Id Is Required.");
        }
        cleaned.put("id", id == null ? null : String.valueOf(id));
        String name = row.get("name") == null ? "" : String.valueOf(row.get("name")).trim();
        if (name.isEmpty()) {
            errors.put(prefix + "name", "Name Is Required.");
        } else if (!names.add(name.toLowerCase(Locale.ROOT))) {
            errors.put(prefix + "name", "Duplicate " + label + " Name.");
        }
        cleaned.put("name", name);
        cleaned.put("quantity", requiredQuantity(row.get("quantity"), prefix + "quantity", errors));
        return cleaned;
    }

    private void putSpeed(Map<String, Object> cleaned, Map<String, Object> row, String prefix, String speedKey,
            Map<String, String> errors) {
        Double speed = optionalNumber(row.get(speedKey), prefix + speedKey, speedKey.equals("speedMps") ? "Speed" : "Max Speed", 0d, null, errors);
        String unit = row.get("speedUnit") == null ? "KMH" : String.valueOf(row.get("speedUnit")).trim().toUpperCase(Locale.ROOT);
        if (!SPEED_UNITS.contains(unit)) {
            errors.put(prefix + "speedUnit", "Speed Unit Must Be Km/H, M/S, Knots, Or Mach.");
            unit = "KMH";
        }
        cleaned.put(speedKey, speed);
        cleaned.put("speedUnit", unit);
    }

    private Integer requiredQuantity(Object raw, String key, Map<String, String> errors) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            errors.put(key, "Quantity Is Required.");
            return null;
        }
        Double number = asDouble(raw);
        if (number == null || number < 0 || number != Math.rint(number)) {
            errors.put(key, "Quantity Must Be A Whole Number Zero Or More.");
            return null;
        }
        return number.intValue();
    }

    private Long requiredId(Object raw, String key, String label, Map<String, String> errors) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            errors.put(key, label + " Is Required.");
            return null;
        }
        Double number = asDouble(raw);
        if (number == null || number <= 0 || number != Math.rint(number)) {
            errors.put(key, label + " Is Required.");
            return null;
        }
        return number.longValue();
    }

    private Double optionalNumber(Object raw, String key, String label, Double min, Double max, Map<String, String> errors) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return null;
        }
        Double number = asDouble(raw);
        if (number == null) {
            errors.put(key, label + " Must Be A Number.");
            return null;
        }
        if (min != null && number < min) {
            errors.put(key, label + " Must Be At Least " + trim(min) + ".");
            return number;
        }
        if (max != null && number > max) {
            errors.put(key, label + " Must Be At Most " + trim(max) + ".");
            return number;
        }
        return number;
    }

    private static Double asDouble(Object raw) {
        if (raw instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String trim(Double value) {
        if (value == Math.rint(value)) {
            return String.valueOf(value.longValue());
        }
        return String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object raw) {
        if (!(raw instanceof List<?> list)) {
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
}
