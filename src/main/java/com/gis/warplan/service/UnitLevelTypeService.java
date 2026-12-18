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

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.PlayingOrbat;
import com.gis.warplan.domain.Side;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.UnitLevelTypeRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.NotFoundException;

/**
 * Reads unit level types. Rows are reference data filled under Enum Management.
 * Filtering follows the node-type convention: an empty scope on either the row or the
 * request means all, so a level with no sides/services is offered everywhere.
 * Min is the deepest allowed depth; max is the shallowest. Max is optional.
 */
@Service
public class UnitLevelTypeService {

    private final UnitLevelTypeRepository repository;
    private final NodeTypeRepository nodeTypes;
    private final SideRepository sides;
    private final ForceServiceLookup forceServices;
    private final StandardOrbatRepository standardOrbats;
    private final PlayingOrbatRepository playingOrbats;
    private final OrbatSupport orbat;

    public UnitLevelTypeService(UnitLevelTypeRepository repository, NodeTypeRepository nodeTypes, SideRepository sides,
            ForceServiceLookup forceServices, StandardOrbatRepository standardOrbats,
            PlayingOrbatRepository playingOrbats, OrbatSupport orbat) {
        this.repository = repository;
        this.nodeTypes = nodeTypes;
        this.sides = sides;
        this.forceServices = forceServices;
        this.standardOrbats = standardOrbats;
        this.playingOrbats = playingOrbats;
        this.orbat = orbat;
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
        apply(row, name, sides, services, minLevel, maxLevel, null);
        return repository.save(row);
    }

    @Transactional
    public UnitLevelType update(Long id, String name, List<Long> sides, List<Long> services, Integer minLevel,
            Integer maxLevel) {
        UnitLevelType row = get(id);
        apply(row, name, sides, services, minLevel, maxLevel, id);
        UnitLevelType saved = repository.save(row);
        recheckPlacements(saved);
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        UnitLevelType row = get(id);
        List<String> holders = typesUsing(id);
        if (!holders.isEmpty()) {
            throw new ConflictException(holders.get(0) + (holders.size() == 1 ? " still uses this level."
                    : " and others still use this level.") + " Change those node types first.");
        }
        repository.delete(row);
    }

    private void apply(UnitLevelType row, String name, List<Long> sides, List<Long> services, Integer minLevel,
            Integer maxLevel, Long exceptId) {
        Map<String, String> errors = new LinkedHashMap<>();
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            errors.put("name", "Enter a name.");
        } else if (trimmedName.length() > 120) {
            errors.put("name", "Name must be 120 characters or fewer.");
        } else {
            repository.findByNameIgnoreCase(trimmedName).ifPresent(existing -> {
                if (exceptId == null || !exceptId.equals(existing.getId())) {
                    errors.put("name", "A unit level type with this name already exists.");
                }
            });
        }
        if (minLevel == null) {
            errors.put("minLevel", "Enter a minimum level.");
        } else if (minLevel < 0) {
            errors.put("minLevel", "Minimum level cannot be negative.");
        }
        if (maxLevel != null) {
            if (maxLevel < 0) {
                errors.put("maxLevel", "Maximum level cannot be negative.");
            } else if (minLevel != null && maxLevel > minLevel) {
                errors.put("maxLevel", "Maximum level must be at most the minimum level.");
            }
        }
        List<Long> cleanSides = normalizeIdList(sides, "sides", errors, knownSideIds(), null);
        List<Long> cleanServices = normalizeIdList(services, "services", errors, forceServices.knownIds(),
                forceServices.activeIds());
        if (!errors.isEmpty()) {
            throw new BadRequestException("The unit level type is not valid.", errors);
        }
        row.setName(trimmedName);
        row.setSides(cleanSides);
        row.setServices(cleanServices);
        row.setMinLevel(minLevel);
        row.setMaxLevel(maxLevel);
    }

    private List<Long> normalizeIdList(List<Long> values, String field, Map<String, String> errors, Set<Long> known,
            Set<Long> active) {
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
            if (known != null && !known.contains(id)) {
                errors.put(field + "[" + index + "]",
                        "services".equals(field) ? "No Force service uses this id." : "No side uses this id.");
                continue;
            }
            if (active != null && known != null && known.contains(id) && !active.contains(id)) {
                errors.put(field + "[" + index + "]", "This Force service is inactive.");
                continue;
            }
            if (!out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private void recheckPlacements(UnitLevelType saved) {
        Map<Long, NodeType> typeById = orbat.typesById();
        Map<Long, UnitLevelType> levels = orbat.levelsById();
        levels.put(saved.getId(), saved);
        boolean used = false;
        for (NodeType type : typeById.values()) {
            if (saved.getId().equals(NodeTypeRules.levelOf(type.getProperties()))) {
                used = true;
                break;
            }
        }
        if (!used) {
            return;
        }
        for (StandardOrbat row : standardOrbats.findAll()) {
            orbat.recheckLevel(row.getOrbatJson(), typeById, levels, saved.getId());
        }
        for (PlayingOrbat row : playingOrbats.findAll()) {
            orbat.recheckLevel(row.getOrbatJson(), typeById, levels, saved.getId());
        }
    }

    private List<String> typesUsing(Long levelId) {
        List<String> names = new ArrayList<>();
        for (NodeType type : nodeTypes.findAll()) {
            if (levelId.equals(NodeTypeRules.levelOf(type.getProperties()))) {
                names.add(type.getName());
            }
        }
        return names;
    }

    private Set<Long> knownSideIds() {
        Set<Long> ids = new HashSet<>();
        for (Side side : sides.findByKind(SideService.KIND_SIDE)) {
            ids.add(side.getId());
        }
        return ids;
    }

    /** Levels whose side and service scopes overlap the selection. Empty scope on either side = all. */
    @Transactional(readOnly = true)
    public List<UnitLevelType> choices(Collection<Long> sideIds, Collection<Long> services) {
        List<UnitLevelType> matches = new ArrayList<>();
        for (UnitLevelType row : list()) {
            if (fitsScope(row, sideIds, services)) {
                matches.add(row);
            }
        }
        return matches;
    }

    /** True when the level can be chosen for this node-type side and Force service selection. */
    public boolean fitsScope(UnitLevelType row, Collection<Long> sideIds, Collection<Long> services) {
        if (row == null) {
            return false;
        }
        return sideMatches(row, normalizeIds(sideIds)) && serviceMatches(row, normalizeIds(services));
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
