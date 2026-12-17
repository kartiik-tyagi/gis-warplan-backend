package com.gis.warplan.service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.enums.EnumEntities;
import com.gis.warplan.repository.ForceServiceRepository;

/**
 * The single Force service list. Node types, unit levels, and arsenal weapons store these ids.
 * Air / Land / Naval labels still map to the three standard-data books.
 */
@Service
public class ForceServiceLookup {

    public static final String LABEL_AIR = "Air";
    public static final String LABEL_LAND = "Land";
    public static final String LABEL_NAVAL = "Naval";

    private final ForceServiceRepository forceServices;

    public ForceServiceLookup(ForceServiceRepository forceServices) {
        this.forceServices = forceServices;
    }

    @Transactional(readOnly = true)
    public List<EnumEntities.ForceService> all() {
        return forceServices.findAll().stream()
                .sorted(Comparator.comparing(
                        (EnumEntities.ForceService row) -> row.getLabel() == null ? "" : row.getLabel(),
                        String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional(readOnly = true)
    public Set<Long> knownIds() {
        Set<Long> ids = new LinkedHashSet<>();
        for (EnumEntities.ForceService row : forceServices.findAll()) {
            if (row.getId() != null) {
                ids.add(row.getId());
            }
        }
        return ids;
    }

    @Transactional(readOnly = true)
    public Set<Long> activeIds() {
        Set<Long> ids = new LinkedHashSet<>();
        for (EnumEntities.ForceService row : forceServices.findAll()) {
            if (row.getId() != null && row.isActive()) {
                ids.add(row.getId());
            }
        }
        return ids;
    }

    @Transactional(readOnly = true)
    public Map<Long, String> labelsById() {
        Map<Long, String> labels = new LinkedHashMap<>();
        for (EnumEntities.ForceService row : forceServices.findAll()) {
            if (row.getId() != null) {
                labels.put(row.getId(), row.getLabel());
            }
        }
        return labels;
    }

    @Transactional(readOnly = true)
    public Map<String, Long> idsByLabel() {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (EnumEntities.ForceService row : forceServices.findAll()) {
            if (row.getLabel() != null && row.getId() != null) {
                ids.put(row.getLabel().trim().toLowerCase(Locale.ROOT), row.getId());
            }
        }
        return ids;
    }

    @Transactional(readOnly = true)
    public Map<String, Long> activeIdsByLabel() {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (EnumEntities.ForceService row : forceServices.findAll()) {
            if (row.isActive() && row.getLabel() != null && row.getId() != null) {
                ids.put(row.getLabel().trim().toLowerCase(Locale.ROOT), row.getId());
            }
        }
        return ids;
    }

    @Transactional(readOnly = true)
    public EnumEntities.ForceService get(Long id) {
        if (id == null) {
            return null;
        }
        return forceServices.findById(id).orElse(null);
    }

    /** Permission that may change arsenal weapons tagged with this Force service. */
    public static String permissionForLabel(String label) {
        String key = label == null ? "" : label.trim().toLowerCase(Locale.ROOT);
        if ("air".equals(key)) {
            return FunctionalityCodes.MANAGE_AIR;
        }
        if ("land".equals(key)) {
            return FunctionalityCodes.MANAGE_LAND;
        }
        if ("naval".equals(key)) {
            return FunctionalityCodes.MANAGE_NAVAL;
        }
        return FunctionalityCodes.MANAGE_STANDARD_ORBAT;
    }

    public static Long asId(Object value) {
        if (value instanceof Number number && number.doubleValue() == number.longValue()) {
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
