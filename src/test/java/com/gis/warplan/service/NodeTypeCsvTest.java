package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.web.BadRequestException;

class NodeTypeCsvTest {

    private final ObjectMapper json = new ObjectMapper();

    private static NodeTypeCsv.Lookups sampleLookups() {
        Map<String, Long> levels = new LinkedHashMap<>();
        long id = 1;
        for (String name : List.of("Alliance", "Side", "Theatre", "Command", "Formation", "Brigade", "Wing",
                "Squadron", "Airbase", "Naval site", "Vessel")) {
            levels.put(name.toLowerCase(), id++);
        }
        return new NodeTypeCsv.Lookups(Map.of(), null, Map.of("air", 1L, "land", 2L, "naval", 3L),
                Set.of(1L, 2L, 3L), Set.of(1L, 2L, 3L), levels, Set.copyOf(levels.values()));
    }

    @Test
    void standardSampleIsAValidHierarchy() throws Exception {
        String text = Files.readString(Path.of("docs/samples/node-types-standard.csv"));
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(text, Set.of(), sampleLookups(), json);
        assertThat(rows).extracting(NodeTypeCsv.Row::code).containsExactly(
                "ALLIANCE", "SIDE", "THEATRE", "GOC", "AOC", "FOC", "NAVAL_AIR", "CORPS", "DIVISION",
                "BRIGADE", "BATTALION", "WING", "SQUADRON", "AIRBASE", "NAVAL_PORT", "NAVAL_SURFACE", "NAVAL_SUBMARINE");
        NodeTypeCsv.Row side = rows.stream().filter(row -> "SIDE".equals(row.code())).findFirst().orElseThrow();
        assertThat(side.root()).isTrue();
        assertThat(side.parents()).containsExactly("ALLIANCE");
        assertThat(side.level()).isEqualTo(sampleLookups().levelIdsByName().get("side"));
        NodeTypeCsv.Row airbase = rows.stream().filter(row -> "AIRBASE".equals(row.code())).findFirst().orElseThrow();
        assertThat(airbase.parents()).containsExactly("SQUADRON", "NAVAL_AIR");
        assertThat(airbase.services()).containsExactly(1L);
        assertThat(rows.stream().map(NodeTypeCsv.Row::code)).doesNotContain("COUNTRY", "LAND_UNIT");
    }

    @Test
    void rejectsABadHeaderAndCollectsRowErrors() {
        assertThatThrownBy(() -> NodeTypeCsv.read("code,name\nSIDE,Side\n", Set.of(), json))
                .isInstanceOf(BadRequestException.class);
        BadRequestException exception = (BadRequestException) catchRead("""
                code,name,description,icon_path,root,parents,sides,services,level,fields_json
                side,Side,,,maybe,MISSING,,,Open,not-json
                SIDE,Side again,,,false,,,,Open,[]
                """);
        assertThat(exception.getFieldErrors()).containsKey("rows[1].root");
        assertThat(exception.getFieldErrors()).containsKey("rows[1].fields_json");
        assertThat(exception.getFieldErrors()).containsKey("rows[2].code");
    }

    @Test
    void quotedJsonRoundTrips() {
        String csv = "code,name,description,icon_path,root,parents,sides,services,level,fields_json\n"
                + "UNIT,Unit,\"A \"\"quoted\"\" note\",,false,SIDE,,,Open,"
                + "\"[{\"\"key\"\":\"\"role\"\",\"\"label\"\":\"\"Role\"\",\"\"type\"\":\"\"choice\"\",\"\"required\"\":true,\"\"options\"\":[\"\"assault\"\"]}]\"\n";
        NodeTypeCsv.Lookups lookups = new NodeTypeCsv.Lookups(Map.of(), null, Map.of(), Set.of(), Set.of(),
                Map.of("open", 9L), Set.of(9L));
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(csv, Set.of("SIDE"), lookups, json);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).description()).isEqualTo("A \"quoted\" note");
        assertThat(rows.get(0).fields()).hasSize(1);
        assertThat(rows.get(0).fields().get(0).get("options")).isEqualTo(List.of("assault"));
        assertThat(rows.get(0).level()).isEqualTo(9L);
    }

    @Test
    void sidesAndServicesByLabelAndLevelByName() {
        String csv = """
                code,name,description,icon_path,root,parents,sides,services,level,fields_json
                UNIT,Unit,,,false,SIDE,Blue|Red,Air|Land,Open,[]
                """;
        NodeTypeCsv.Lookups lookups = new NodeTypeCsv.Lookups(
                Map.of("blue", 10L, "red", 20L), Set.of(10L, 20L),
                Map.of("air", 1L, "land", 2L), Set.of(1L, 2L), Set.of(1L, 2L),
                Map.of("open", 9L), Set.of(9L));
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(csv, Set.of("SIDE"), lookups, json);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).sides()).containsExactly(10L, 20L);
        assertThat(rows.get(0).services()).containsExactly(1L, 2L);
        assertThat(rows.get(0).level()).isEqualTo(9L);
    }

    @Test
    void unknownServiceOrLevelFailsTheRow() {
        NodeTypeCsv.Lookups lookups = new NodeTypeCsv.Lookups(Map.of(), null, Map.of("air", 1L), Set.of(1L), Set.of(1L),
                Map.of("open", 9L), Set.of(9L));
        BadRequestException exception = (BadRequestException) catchRead("""
                code,name,description,icon_path,root,parents,sides,services,level,fields_json
                UNIT,Unit,,,false,,,Space,Missing,[]
                """, lookups);
        assertThat(exception.getFieldErrors()).containsKey("rows[1].services");
        assertThat(exception.getFieldErrors()).containsKey("rows[1].level");
    }

    private BadRequestException catchRead(String csv) {
        return catchRead(csv, NodeTypeCsv.Lookups.empty());
    }

    private BadRequestException catchRead(String csv, NodeTypeCsv.Lookups lookups) {
        try {
            NodeTypeCsv.read(csv, Set.of(), lookups, json);
        } catch (BadRequestException exception) {
            return exception;
        }
        throw new AssertionError("Expected the CSV to be rejected.");
    }
}
