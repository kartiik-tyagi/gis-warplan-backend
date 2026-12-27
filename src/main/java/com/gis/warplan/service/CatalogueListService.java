package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.enums.EnumMutable;
import com.gis.warplan.security.UserPrincipal;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.CataloguePageResponse;
import com.gis.warplan.web.ListPaging;
import com.gis.warplan.web.NotFoundException;

/**
 * Pages one standard-data catalogue for a side. Search and filters run here so the list screen
 * does not download the whole book.
 */
@Service
public class CatalogueListService {

    private static final Map<String, String> NAVAL_KEYS = Map.of(
            "aircraft", "aircraft",
            "helicopters", "helicopters",
            "surface", "surfaceClasses",
            "submarines", "submarineClasses",
            "systems", "subSurfaceSystems",
            "mines", "mines");

    private static final Map<String, String> BOOK_LABEL = Map.of(
            "air", "Air",
            "land", "Land",
            "naval", "Naval");

    private final StandardOrbatService orbats;
    private final NodeTypeService nodeTypes;
    private final EnumCatalogService enums;
    private final AccessService access;

    public CatalogueListService(StandardOrbatService orbats, NodeTypeService nodeTypes, EnumCatalogService enums,
            AccessService access) {
        this.orbats = orbats;
        this.nodeTypes = nodeTypes;
        this.enums = enums;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public CataloguePageResponse page(Long sideId, String book, String catalogue, String query, String service,
            int page, int size) {
        String bookKey = book == null ? "" : book.trim().toLowerCase(Locale.ROOT);
        String catalogueKey = catalogue == null ? "" : catalogue.trim().toLowerCase(Locale.ROOT);
        StandardOrbat orbat;
        try {
            orbat = orbats.get(sideId);
        } catch (NotFoundException missing) {
            return CataloguePageResponse.missing(page, size);
        }
        Map<String, Object> metadata = orbat.getMetadata() == null ? Map.of() : orbat.getMetadata();
        List<Map<String, Object>> rows = switch (bookKey) {
            case "air" -> airRows(metadata, catalogueKey);
            case "naval" -> navalRows(metadata, catalogueKey);
            case "misc" -> miscRows(metadata, catalogueKey);
            case "land" -> landRows(metadata, catalogueKey);
            case "arsenal" -> arsenalRows(metadata, catalogueKey, service);
            default -> throw new BadRequestException("Unknown catalogue book.");
        };
        List<Map<String, Object>> matched = rows.stream()
                .filter(row -> ListPaging.matches(query, row.get("name"), row.get("label"), row.get("short_name"),
                        row.get("detail"), row.get("id")))
                .sorted(Comparator.comparing(row -> ListPaging.text(row.get("name") != null ? row.get("name") : row.get("label")),
                        String.CASE_INSENSITIVE_ORDER))
                .toList();
        return CataloguePageResponse.of(matched, page, size);
    }

    private List<Map<String, Object>> airRows(Map<String, Object> metadata, String catalogue) {
        if (!"aircraft".equals(catalogue)) {
            throw new BadRequestException("Unknown air catalogue.");
        }
        return copyRows(book(metadata, "air").get("aircraft"));
    }

    private List<Map<String, Object>> navalRows(Map<String, Object> metadata, String catalogue) {
        String key = NAVAL_KEYS.get(catalogue);
        if (key == null) {
            throw new BadRequestException("Unknown naval catalogue.");
        }
        return copyRows(book(metadata, "naval").get(key));
    }

    private List<Map<String, Object>> miscRows(Map<String, Object> metadata, String catalogue) {
        if (!List.of("lrv", "radars", "sagw", "uav", "ucav").contains(catalogue)) {
            throw new BadRequestException("Unknown miscellaneous catalogue.");
        }
        return copyRows(book(metadata, "misc").get(catalogue));
    }

    private List<Map<String, Object>> landRows(Map<String, Object> metadata, String catalogue) {
        if ("operations".equals(catalogue)) {
            return copyRows(book(metadata, "land").get("operations"));
        }
        if (!"resources".equals(catalogue)) {
            throw new BadRequestException("Unknown land catalogue.");
        }
        Long landServiceId = forceServiceId("Land");
        Map<String, Object> land = book(metadata, "land");
        Map<String, Object> arsenal = book(metadata, "arsenal");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (NodeType type : nodeTypes.list()) {
            if (!landResourcesChecked(type, landServiceId)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", type.getId());
            row.put("name", type.getName());
            row.put("forcePotential", forcePotential(resourceFor(land, type.getId()), arsenal));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> arsenalRows(Map<String, Object> metadata, String catalogue, String service) {
        if (!"weapons".equals(catalogue)) {
            throw new BadRequestException("Unknown arsenal catalogue.");
        }
        String label = BOOK_LABEL.get(service == null ? "" : service.trim().toLowerCase(Locale.ROOT));
        if (label == null) {
            throw new BadRequestException("service must be air, land, or naval.");
        }
        Long serviceId = forceServiceId(label);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> weapon : copyRows(book(metadata, "arsenal").get("weapons"))) {
            if (serviceId != null && String.valueOf(serviceId).equals(String.valueOf(weapon.get("service")))) {
                Map<String, Object> props = weapon.get("props") instanceof Map<?, ?> map ? cast(map) : Map.of();
                Object potential = props.get("potential");
                weapon.put("detail", potential == null ? "" : String.valueOf(potential));
                rows.add(weapon);
            }
        }
        return rows;
    }

    private Long forceServiceId(String label) {
        UserPrincipal principal = access.requirePrincipal();
        boolean manage = access.hasFunctionality(com.gis.warplan.domain.FunctionalityCodes.MANAGE_ENUMS);
        for (EnumMutable row : enums.choices(enums.requireList("force-service"), null, principal.roleIds(), manage)) {
            if (label.equalsIgnoreCase(row.getLabel())) {
                return row.getId();
            }
        }
        return null;
    }

    private boolean landResourcesChecked(NodeType type, Long landServiceId) {
        Map<String, Object> properties = type.getProperties() == null ? Map.of() : type.getProperties();
        List<Long> services = ListPaging.numbers(properties.get("services"));
        boolean eligible = services.isEmpty() || (landServiceId != null && services.contains(landServiceId));
        if (!eligible) {
            return false;
        }
        Object stored = properties.get("landUnitResources");
        return stored instanceof Boolean flag ? flag : true;
    }

    private Map<String, Object> resourceFor(Map<String, Object> land, Long nodeTypeId) {
        for (Map<String, Object> row : copyRows(land.get("nodeTypeResources"))) {
            if (String.valueOf(nodeTypeId).equals(String.valueOf(row.get("nodeTypeId")))) {
                return row;
            }
        }
        return Map.of();
    }

    private double forcePotential(Map<String, Object> resources, Map<String, Object> arsenal) {
        double extra = ListPaging.asDouble(resources.get("forcePotentialExtra") != null
                ? resources.get("forcePotentialExtra")
                : resources.get("resourcePotential"));
        double weapons = 0;
        Object raw = resources.get("weapons");
        if (raw instanceof List<?> items) {
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                Map<String, Object> line = cast(map);
                double qty = ListPaging.asDouble(line.get("quantity"));
                if (qty <= 0) {
                    qty = 1;
                }
                weapons += weaponPotential(arsenal, line.get("weaponId")) * qty;
            }
        }
        return weapons + extra;
    }

    private double weaponPotential(Map<String, Object> arsenal, Object weaponId) {
        for (Map<String, Object> weapon : copyRows(arsenal.get("weapons"))) {
            if (!String.valueOf(weaponId).equals(String.valueOf(weapon.get("id")))) {
                continue;
            }
            Map<String, Object> props = weapon.get("props") instanceof Map<?, ?> map ? cast(map) : Map.of();
            Object potential = props.get("potential") != null ? props.get("potential")
                    : props.get("oli") != null ? props.get("oli") : props.get("wei");
            return ListPaging.asDouble(potential);
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> book(Map<String, Object> metadata, String name) {
        Object std = metadata.get("std");
        if (!(std instanceof Map<?, ?> stdMap)) {
            return Map.of();
        }
        Object book = stdMap.get(name);
        return book instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static List<Map<String, Object>> copyRows(Object raw) {
        if (!(raw instanceof List<?> items)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof Map<?, ?> map) {
                rows.add(new LinkedHashMap<>(cast(map)));
            }
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
