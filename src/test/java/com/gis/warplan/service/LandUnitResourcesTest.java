package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.web.BadRequestException;

class LandUnitResourcesTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void missingFlagIsCheckedForLandAndAllServices() {
        assertThat(NodeTypeRules.hasLandUnitResources(Map.of("services", List.of()), 2L)).isTrue();
        assertThat(NodeTypeRules.hasLandUnitResources(Map.of("services", List.of(1L, 2L)), 2L)).isTrue();
        assertThat(NodeTypeRules.hasLandUnitResources(Map.of("services", List.of(1L)), 2L)).isFalse();

        Map<String, Object> unchecked = Map.of("services", List.of(2L), "landUnitResources", false);
        assertThat(NodeTypeRules.hasLandUnitResources(unchecked, 2L)).isFalse();
    }

    @Test
    void storesTheCheckboxAndRejectsANonBoolean() {
        Map<String, Object> incoming = new LinkedHashMap<>();
        incoming.put("root", false);
        incoming.put("fields", List.of());
        incoming.put("landUnitResources", false);
        assertThat(NodeTypeRules.normalize(incoming, "DIVISION", Set.of()).get("landUnitResources")).isEqualTo(false);

        incoming.put("landUnitResources", "yes");
        assertThatThrownBy(() -> NodeTypeRules.normalize(incoming, "DIVISION", Set.of()))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void csvCarriesTheCheckboxAndAcceptsTheOlderHeader() {
        NodeTypeCsv.Lookups lookups = new NodeTypeCsv.Lookups(Map.of(), null, Map.of("land", 2L),
                Set.of(2L), Set.of(2L), Map.of("formation", 1L), Set.of(1L));
        String withColumn = """
                code,name,description,icon_path,root,parents,sides,services,level,fields_json,land_unit_resources
                DIVISION,Division,,,false,,,Land,Formation,[],false
                """;
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(withColumn, Set.of(), lookups, json);
        assertThat(rows.get(0).properties().get("landUnitResources")).isEqualTo(false);
        assertThat(rows.get(0).landUnitResourcesSpecified()).isTrue();

        String legacy = """
                code,name,description,icon_path,root,parents,sides,services,level,fields_json
                DIVISION,Division,,,false,,,Land,Formation,[]
                """;
        List<NodeTypeCsv.Row> oldRows = NodeTypeCsv.read(legacy, Set.of(), lookups, json);
        assertThat(oldRows.get(0).landUnitResourcesSpecified()).isFalse();
        assertThat(oldRows.get(0).properties()).doesNotContainKey("landUnitResources");

        NodeType type = new NodeType();
        type.setCode("DIVISION");
        type.setName("Division");
        type.setProperties(Map.of("landUnitResources", false, "root", false, "fields", List.of()));
        assertThat(NodeTypeCsv.write(List.of(type), json)).contains("land_unit_resources").contains(",false");
    }

    @Test
    void rejectsInvalidNodeResources() {
        NodeTypeRepository repository = mock(NodeTypeRepository.class);
        NodeType type = new NodeType();
        type.setId(7L);
        when(repository.findAll()).thenReturn(List.of(type));
        LandResourceValidator validator = new LandResourceValidator(repository);

        Map<String, Object> valid = new LinkedHashMap<>();
        valid.put("nodeTypeId", 7);
        valid.put("detectionRangeM", 5000);
        valid.put("detectionRangeUnit", "KM");
        valid.put("speedDayMps", 10);
        valid.put("speedDayUnit", "KMH");
        valid.put("forcePotentialExtra", 2);
        Map<String, Object> metadata = Map.of("std", Map.of("land", Map.of("nodeTypeResources", List.of(valid))));
        validator.validateLandBook(metadata);

        Map<String, Object> negative = new LinkedHashMap<>(valid);
        negative.put("frontageM", -1);
        assertThatThrownBy(() -> validator.validateLandBook(
                Map.of("std", Map.of("land", Map.of("nodeTypeResources", List.of(negative))))))
                .isInstanceOf(BadRequestException.class);

        Map<String, Object> badUnit = new LinkedHashMap<>(valid);
        badUnit.put("depthUnit", "FEET");
        assertThatThrownBy(() -> validator.validateNodes(
                Map.of("nodes", List.of(Map.of("name", "1 Division", "landResources", badUnit))), null))
                .isInstanceOf(BadRequestException.class);

        Map<String, Object> unknownType = new LinkedHashMap<>(valid);
        unknownType.put("nodeTypeId", 99);
        assertThatThrownBy(() -> validator.validateLandBook(
                Map.of("std", Map.of("land", Map.of("nodeTypeResources", List.of(unknownType))))))
                .isInstanceOf(BadRequestException.class);

        Map<String, Object> counted = new LinkedHashMap<>(valid);
        counted.put("officers", 2);
        counted.put("aVehicles", 1);
        counted.put("mcVehicles", 1);
        counted.put("totalVehicles", 2);
        counted.put("totalMinusMc", 1);
        validator.validateLandBook(Map.of("std", Map.of("land", Map.of("nodeTypeResources", List.of(counted)))));

        Map<String, Object> badMinus = new LinkedHashMap<>(counted);
        badMinus.put("totalMinusMc", 3);
        assertThatThrownBy(() -> validator.validateLandBook(
                Map.of("std", Map.of("land", Map.of("nodeTypeResources", List.of(badMinus))))))
                .isInstanceOf(BadRequestException.class);
    }
}
