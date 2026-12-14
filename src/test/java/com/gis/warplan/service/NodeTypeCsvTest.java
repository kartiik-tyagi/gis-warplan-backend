package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.web.BadRequestException;

class NodeTypeCsvTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void standardSampleIsAValidHierarchy() throws Exception {
        String text = Files.readString(Path.of("docs/samples/node-types-standard.csv"));
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(text, Set.of(), json);
        assertThat(rows).extracting(NodeTypeCsv.Row::code).containsExactly(
                "ALLIANCE", "SIDE", "THEATRE", "GOC", "AOC", "FOC", "NAVAL_AIR", "CORPS", "DIVISION",
                "BRIGADE", "BATTALION", "WING", "SQUADRON", "AIRBASE", "NAVAL_PORT", "NAVAL_SURFACE", "NAVAL_SUBMARINE");
        NodeTypeCsv.Row side = rows.stream().filter(row -> "SIDE".equals(row.code())).findFirst().orElseThrow();
        assertThat(side.root()).isTrue();
        assertThat(side.parents()).containsExactly("ALLIANCE");
        NodeTypeCsv.Row airbase = rows.stream().filter(row -> "AIRBASE".equals(row.code())).findFirst().orElseThrow();
        assertThat(airbase.parents()).containsExactly("SQUADRON", "NAVAL_AIR");
        assertThat(rows.stream().map(NodeTypeCsv.Row::code)).doesNotContain("COUNTRY", "LAND_UNIT");
    }

    @Test
    void rejectsABadHeaderAndCollectsRowErrors() {
        assertThatThrownBy(() -> NodeTypeCsv.read("code,name\nSIDE,Side\n", Set.of(), json))
                .isInstanceOf(BadRequestException.class);
        BadRequestException exception = (BadRequestException) catchRead("""
                code,name,description,icon_path,root,parents,fields_json
                side,Side,,,maybe,MISSING,not-json
                SIDE,Side again,,,false,,[]
                """);
        assertThat(exception.getFieldErrors()).containsKey("rows[1].root");
        assertThat(exception.getFieldErrors()).containsKey("rows[1].fields_json");
        assertThat(exception.getFieldErrors()).containsKey("rows[2].code");
    }

    @Test
    void quotedJsonRoundTrips() {
        String csv = "code,name,description,icon_path,root,parents,fields_json\n"
                + "UNIT,Unit,\"A \"\"quoted\"\" note\",,false,SIDE,"
                + "\"[{\"\"key\"\":\"\"role\"\",\"\"label\"\":\"\"Role\"\",\"\"type\"\":\"\"choice\"\",\"\"required\"\":true,\"\"options\"\":[\"\"assault\"\"]}]\"\n";
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(csv, Set.of("SIDE"), json);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).description()).isEqualTo("A \"quoted\" note");
        assertThat(rows.get(0).fields()).hasSize(1);
        assertThat(rows.get(0).fields().get(0).get("options")).isEqualTo(List.of("assault"));
    }

    @Test
    void sidesAndServicesRoundTripByName() {
        String csv = """
                code,name,description,icon_path,root,parents,sides,services,fields_json
                UNIT,Unit,,,false,SIDE,Blue|Red,LAND|AIR,[]
                """;
        List<NodeTypeCsv.Row> rows = NodeTypeCsv.read(csv, Set.of("SIDE"),
                java.util.Map.of("blue", 10L, "red", 20L), Set.of(10L, 20L), json);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).sides()).containsExactly(10L, 20L);
        assertThat(rows.get(0).services()).containsExactly("LAND", "AIR");
    }

    private BadRequestException catchRead(String csv) {
        try {
            NodeTypeCsv.read(csv, Set.of(), json);
        } catch (BadRequestException exception) {
            return exception;
        }
        throw new AssertionError("Expected the CSV to be rejected.");
    }
}
