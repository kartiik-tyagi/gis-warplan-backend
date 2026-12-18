package com.gis.warplan.service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.Asset;
import com.gis.warplan.domain.AssetKind;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.UnitLevelTypeRepository;

/**
 * Creates the Side and Alliance levels and root node types when a fresh install
 * does not have them yet. Existing rows are reused and left unchanged.
 */
@Service
public class RootCatalogueService {

    private static final Logger log = LogManager.getLogger(RootCatalogueService.class);

    private final UnitLevelTypeRepository levels;
    private final NodeTypeRepository nodeTypes;
    private final UnitLevelTypeService levelService;
    private final NodeTypeService nodeTypeService;
    private final AssetService assets;
    private final AuditService audit;

    public RootCatalogueService(UnitLevelTypeRepository levels, NodeTypeRepository nodeTypes,
            UnitLevelTypeService levelService, NodeTypeService nodeTypeService, AssetService assets, AuditService audit) {
        this.levels = levels;
        this.nodeTypes = nodeTypes;
        this.levelService = levelService;
        this.nodeTypeService = nodeTypeService;
        this.assets = assets;
        this.audit = audit;
    }

    /** Side level and SIDE type, creating either when it is missing. */
    @Transactional
    public NodeType ensureSide() {
        UnitLevelType level = ensureLevel("Side", 1, 1);
        return nodeTypes.findByCode(NodeTypeService.CODE_SIDE).orElseGet(() -> createSideType(level));
    }

    /** Alliance level and ALLIANCE type, creating either when it is missing. */
    @Transactional
    public NodeType ensureAlliance() {
        UnitLevelType level = ensureLevel("Alliance", 0, 0);
        return nodeTypes.findByCode(NodeTypeService.CODE_ALLIANCE).orElseGet(() -> createAllianceType(level));
    }

    private UnitLevelType ensureLevel(String name, int minLevel, Integer maxLevel) {
        return levels.findByNameIgnoreCase(name).orElseGet(() -> {
            UnitLevelType created = levelService.create(name, List.of(), List.of(), minLevel, maxLevel);
            log.info("unit_level.ensured name={} id={}", created.getName(), created.getId());
            audit.record("CREATE", "UnitLevelType", created.getId(), "Unit level " + created.getName() + " created",
                    Map.of("ensured", true));
            return created;
        });
    }

    private NodeType createSideType(UnitLevelType level) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("root", true);
        properties.put("fields", List.of());
        properties.put("level", level.getId());
        if (nodeTypes.findByCode(NodeTypeService.CODE_ALLIANCE).isPresent()) {
            properties.put("parents", List.of(NodeTypeService.CODE_ALLIANCE));
        }
        NodeType created = nodeTypeService.create(NodeTypeService.CODE_SIDE, "Side",
                "The side at the root of a standard ORBAT. May also sit under an alliance",
                sharedSymbol("Side"), properties);
        log.info("node_type.ensured code=SIDE id={}", created.getId());
        return created;
    }

    private NodeType createAllianceType(UnitLevelType level) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("root", true);
        properties.put("fields", List.of());
        properties.put("level", level.getId());
        NodeType created = nodeTypeService.create(NodeTypeService.CODE_ALLIANCE, "Alliance",
                "The side at the root of an alliance ORBAT", sharedSymbol("Alliance"), properties);
        log.info("node_type.ensured code=ALLIANCE id={}", created.getId());
        return created;
    }

    /** Shared Symbols file named like the type, or null when none is stored. */
    private String sharedSymbol(String typeName) {
        String expected = symbolFile(typeName);
        if (expected.isEmpty()) {
            return null;
        }
        try {
            return assets.list(AssetKind.ICON, null, true, null).stream()
                    .filter(asset -> asset.getOriginalName() != null
                            && asset.getOriginalName().trim().equalsIgnoreCase(expected)
                            && asset.getStorageKey() != null
                            && asset.getStorageKey().toLowerCase(Locale.ROOT).endsWith(".svg"))
                    .min(Comparator.comparing(Asset::getStorageKey, String.CASE_INSENSITIVE_ORDER))
                    .map(Asset::getStorageKey)
                    .orElse(null);
        } catch (RuntimeException exception) {
            log.info("node_type.symbol_skipped name={} reason={}", typeName, exception.getMessage());
            return null;
        }
    }

    static String symbolFile(String name) {
        String value = name == null ? "" : name.trim();
        value = value.replaceAll("[\\\\/]+", "");
        value = value.replaceAll("[^A-Za-z0-9._ -]", "_");
        if (value.isBlank() || value.equals(".") || value.equals("..")) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT).endsWith(".svg") ? value : value + ".svg";
    }
}
