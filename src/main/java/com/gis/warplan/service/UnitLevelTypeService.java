package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.repository.UnitLevelTypeRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.NotFoundException;

/**
 * Reads unit level types. Rows are reference data filled under Enum Management.
 * Filtering follows the node-type convention: an empty scope on either the row or the
 * request means all, so a level with no sides/services is offered everywhere.
 */
@Service
public class UnitLevelTypeService {

    private final UnitLevelTypeRepository repository;

    public UnitLevelTypeService(UnitLevelTypeRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<UnitLevelType> list() {
        return repository.findAll(Sort.by(Sort.Order.asc("name").ignoreCase()));
    }

    @Transactional(readOnly = true)
    public UnitLevelType get(Long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Unit level type not found."));
    }

    @Transactional
    public UnitLevelType create(String name, List<Long> sides, List<Long> services, Integer minLevel, Integer maxLevel) {
        UnitLevelType row = new UnitLevelType();
        apply(row, name, sides, services, minLevel, maxLevel);
        return repository.save(row);
    }

    @Transactional
    public UnitLevelType update(Long id, String name, List<Long> sides, List<Long> services, Integer minLevel,
            Integer maxLevel) {
        UnitLevelType row = get(id);
        apply(row, name, sides, services, minLevel, maxLevel);
        return repository.save(row);
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(get(id));
    }

    /** Validates and writes the editable fields. Empty sides/services mean all; max level is optional. */
    private static void apply(UnitLevelType row, String name, List<Long> sides, List<Long> services, Integer minLevel,
            Integer maxLevel) {
        Map<String, String> errors = new LinkedHashMap<>();
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            errors.put("name", "Enter a name.");
        } else if (trimmedName.length() > 120) {
            errors.put("name", "Name must be 120 characters or fewer.");
        }
        if (minLevel == null) {
            errors.put("minLevel", "Enter a minimum level.");
        }
        if (maxLevel != null && minLevel != null && maxLevel < minLevel) {
            errors.put("maxLevel", "Maximum level must be at least the minimum level.");
        }
        List<Long> cleanSides = normalizeIdList(sides, "sides", errors);
        List<Long> cleanServices = normalizeIdList(services, "services", errors);
        if (!errors.isEmpty()) {
            throw new BadRequestException("The unit level type is not valid.", errors);
        }
        row.setName(trimmedName);
        row.setSides(cleanSides);
        row.setServices(cleanServices);
        row.setMinLevel(minLevel);
        row.setMaxLevel(maxLevel);
    }

    private static List<Long> normalizeIdList(List<Long> values, String field, Map<String, String> errors) {
        List<Long> out = new ArrayList<>();
        if (values == null) {
            return out;
        }
        for (int index = 0; index < values.size(); index++) {
            Long id = values.get(index);
            if (id == null || id <= 0) {
                errors.put(field + "[" + index + "]", "Each " + field + " entry must be a positive id.");
                continue;
            }
            if (!out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /** Levels whose side and service scopes overlap the selection. Empty scope on either side = all. */
    @Transactional(readOnly = true)
    public List<UnitLevelType> choices(Collection<Long> sideIds, Collection<Long> services) {
        Set<Long> selectedSides = normalizeIds(sideIds);
        Set<Long> selectedServices = normalizeIds(services);
        List<UnitLevelType> matches = new ArrayList<>();
        for (UnitLevelType row : list()) {
            if (sideMatches(row, selectedSides) && serviceMatches(row, selectedServices)) {
                matches.add(row);
            }
        }
        return matches;
    }

    private static boolean sideMatches(UnitLevelType row, Set<Long> selectedSides) {
        List<Long> rowSides = row.getSides();
        if (rowSides == null || rowSides.isEmpty() || selectedSides.isEmpty()) {
            return true;
        }
        for (Long id : rowSides) {
            if (id != null && selectedSides.contains(id)) {
                return true;
            }
        }
        return false;
    }

    private static boolean serviceMatches(UnitLevelType row, Set<Long> selectedServices) {
        List<Long> rowServices = row.getServices();
        if (rowServices == null || rowServices.isEmpty() || selectedServices.isEmpty()) {
            return true;
        }
        for (Long id : rowServices) {
            if (id != null && selectedServices.contains(id)) {
                return true;
            }
        }
        return false;
    }

    private static Set<Long> normalizeIds(Collection<Long> values) {
        Set<Long> ids = new HashSet<>();
        if (values != null) {
            for (Long id : values) {
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }
}
