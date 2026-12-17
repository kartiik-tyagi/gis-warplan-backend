package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.web.BadRequestException;

class OrbatPlacementTest {

    @Test
    void depthZeroNeedsRootAndMinEightyEightAllowsOneThroughEightyEight() {
        UnitLevelType open = level(1L, 88, null);
        assertThat(OrbatPlacement.depthAllowed(0, true, open)).isTrue();
        assertThat(OrbatPlacement.depthAllowed(0, false, open)).isFalse();
        assertThat(OrbatPlacement.depthAllowed(1, false, open)).isTrue();
        assertThat(OrbatPlacement.depthAllowed(88, false, open)).isTrue();
        assertThat(OrbatPlacement.depthAllowed(89, false, open)).isFalse();
    }

    @Test
    void maxFiveRejectsDepthFour() {
        UnitLevelType band = level(2L, 10, 5);
        assertThat(OrbatPlacement.depthAllowed(4, false, band)).isFalse();
        assertThat(OrbatPlacement.depthAllowed(5, false, band)).isTrue();
        assertThat(OrbatPlacement.depthAllowed(10, false, band)).isTrue();
        assertThat(OrbatPlacement.depthAllowed(11, false, band)).isFalse();
    }

    @Test
    void nonRootRejectsDepthZeroEvenWhenTheBandIncludesIt() {
        UnitLevelType band = level(3L, 5, 0);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        Map<String, Object> node = node("n1", null, 1L, 1L);
        byId.put("n1", node);
        NodeType type = type(1L, "Wing", false, 3L, null);
        assertThatThrownBy(() -> OrbatPlacement.check(node, type, type.getProperties(), byId, Map.of(1L, type),
                Map.of(3L, band)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Wing can sit at the root only when it is a Root Type.");
    }

    @Test
    void missingLevelIsUnplaceable() {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        Map<String, Object> node = node("n1", null, 1L, 1L);
        byId.put("n1", node);
        NodeType type = type(1L, "Side", true, null, null);
        assertThatThrownBy(() -> OrbatPlacement.check(node, type, type.getProperties(), byId, Map.of(1L, type), Map.of()))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Side needs a Unit Level Type.");
    }

    @Test
    void allianceSideMaySitAtDepthOneWhenTheSideLevelAllowsIt() {
        UnitLevelType sideBand = level(1L, 1, 1);
        NodeType alliance = type(1L, "Alliance", true, 2L, null);
        NodeType side = type(2L, "Side", true, 1L, null);
        Map<String, Object> root = node("alliance", null, 1L, 8L);
        Map<String, Object> member = node("side", "alliance", 2L, 9L);
        Map<String, Map<String, Object>> byId = Map.of("alliance", root, "side", member);
        UnitLevelType allianceBand = level(2L, 0, 0);
        OrbatPlacement.check(member, side, side.getProperties(), byId, Map.of(1L, alliance, 2L, side),
                Map.of(1L, sideBand, 2L, allianceBand));
        assertThat(OrbatPlacement.depthOf(member, byId)).isEqualTo(1);
        assertThat(OrbatPlacement.depthAllowed(0, true, sideBand)).isTrue();
    }

    @Test
    void childForceServiceMustOverlapTheParentType() {
        UnitLevelType open = level(1L, 88, null);
        NodeType parentType = type(1L, "Side", true, 1L, java.util.List.of(1L));
        NodeType childType = type(2L, "Wing", false, 1L, java.util.List.of(2L));
        Map<String, Object> parent = node("root", null, 1L, 9L);
        Map<String, Object> child = node("wing", "root", 2L, 9L);
        Map<String, Map<String, Object>> byId = Map.of("root", parent, "wing", child);
        assertThatThrownBy(() -> OrbatPlacement.check(child, childType, childType.getProperties(), byId,
                Map.of(1L, parentType, 2L, childType), Map.of(1L, open)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Wing cannot sit under Side for this Force service.");
    }

    private static UnitLevelType level(Long id, int min, Integer max) {
        UnitLevelType row = new UnitLevelType();
        row.setId(id);
        row.setName("L" + id);
        row.setMinLevel(min);
        row.setMaxLevel(max);
        return row;
    }

    private static NodeType type(Long id, String name, boolean root, Long level, java.util.List<Long> services) {
        NodeType type = new NodeType();
        type.setId(id);
        type.setName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("root", root);
        if (level != null) {
            properties.put("level", level);
        }
        if (services != null) {
            properties.put("services", services);
        }
        type.setProperties(properties);
        return type;
    }

    private static Map<String, Object> node(String id, String parentId, Long typeId, Long sideId) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("parentId", parentId);
        node.put("nodeTypeId", typeId);
        node.put("homeSideId", sideId);
        node.put("name", id);
        return node;
    }
}
