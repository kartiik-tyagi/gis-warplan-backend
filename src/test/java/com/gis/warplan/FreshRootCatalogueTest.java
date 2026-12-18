package com.gis.warplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import com.gis.warplan.repository.StandardOrbatRepository;

/**
 * Fresh database: no SIDE or ALLIANCE type. Creating a side or alliance must create those rows
 * and the standard root.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:freshroots;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class FreshRootCatalogueTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private StandardOrbatRepository standardOrbats;

    @Test
    void sideAndAllianceCreateTheirCatalogueAndRoots() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        assertThat(codes(admin)).doesNotContain("SIDE", "ALLIANCE");

        Map alpha = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Alpha " + suffix)));
        Long alphaId = id(alpha);
        assertThat(codes(admin)).contains("SIDE");
        assertThat(levelNames(admin)).contains("Side");

        Map orbat = (Map) call(admin, HttpMethod.GET, "/api/v1/sides/" + alphaId + "/standard-orbat", null).getBody();
        List<Map> nodes = (List<Map>) ((Map) orbat.get("orbatJson")).get("nodes");
        assertThat(nodes).hasSize(1);
        assertThat(nodes.get(0).get("name")).isEqualTo("Alpha " + suffix);
        assertThat(nodes.get(0).get("parentId")).isNull();

        Long sideTypeId = typeId(admin, "SIDE");
        Map bravo = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Bravo " + suffix)));
        Long bravoId = id(bravo);
        assertThat(typeId(admin, "SIDE")).isEqualTo(sideTypeId);

        standardOrbats.deleteAll(standardOrbats.findBySideId(bravoId));
        assertThat(call(admin, HttpMethod.GET, "/api/v1/sides/" + bravoId + "/standard-orbat", null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<Object> repaired = call(admin, HttpMethod.POST, "/api/v1/sides/" + bravoId + "/standard-orbat", null);
        assertThat(repaired.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map bravoOrbat = (Map) repaired.getBody();
        assertThat((List) ((Map) bravoOrbat.get("orbatJson")).get("nodes")).hasSize(1);

        standardOrbats.deleteAll(standardOrbats.findBySideId(alphaId));
        Map scenario = created(call(admin, HttpMethod.POST, "/api/v1/scenarios", Map.of("name", "Scn " + suffix)));
        Long scenarioId = id(scenario);
        Map game = created(call(admin, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/games",
                Map.of("name", "Game " + suffix)));
        Long gameId = id(game);

        ResponseEntity<Object> replica = call(admin, HttpMethod.POST,
                "/api/v1/games/" + gameId + "/playing-orbats/replica", Map.of("sideId", alphaId));
        assertThat(replica.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(standardOrbats.findBySideId(alphaId)).hasSize(1);

        Map charlie = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Charlie " + suffix)));
        Long charlieId = id(charlie);
        standardOrbats.deleteAll(standardOrbats.findBySideId(charlieId));

        Long allianceTheme = id(created(call(admin, HttpMethod.POST, "/api/v1/themes",
                Map.of("name", "Pact theme " + suffix, "configJson", Map.of("mode", "dark")))));
        assertThat(codes(admin)).doesNotContain("ALLIANCE");
        ResponseEntity<Object> alliance = call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/alliances",
                Map.of("name", "Pact " + suffix, "colour", "#aabbcc", "themeId", allianceTheme,
                        "memberSideIds", List.of(bravoId, charlieId)));
        assertThat(alliance.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(codes(admin)).contains("ALLIANCE");
        assertThat(levelNames(admin)).contains("Alliance");
        assertThat(standardOrbats.findBySideId(charlieId)).hasSize(1);

        Map allianceBody = (Map) alliance.getBody();
        Long playingId = ((Number) allianceBody.get("playingOrbatId")).longValue();
        Map playing = (Map) call(admin, HttpMethod.GET,
                "/api/v1/games/" + gameId + "/playing-orbats/" + playingId, null).getBody();
        List<Map> playingNodes = (List<Map>) ((Map) playing.get("orbatJson")).get("nodes");
        assertThat(playingNodes).hasSize(3);
        assertThat(playingNodes.get(0).get("name")).isEqualTo("Pact " + suffix);
        assertThat(playingNodes.get(0).get("parentId")).isNull();

        Long allianceTypeId = typeId(admin, "ALLIANCE");
        Map delta = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Delta " + suffix)));
        assertThat(typeId(admin, "SIDE")).isEqualTo(sideTypeId);
        assertThat(typeId(admin, "ALLIANCE")).isEqualTo(allianceTypeId);
        assertThat(delta.get("name")).isEqualTo("Delta " + suffix);
    }

    private List<String> codes(String admin) {
        List<Map> rows = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/node-types", null).getBody();
        return rows.stream().map(row -> String.valueOf(row.get("code"))).toList();
    }

    private List<String> levelNames(String admin) {
        List<Map> rows = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/unit-level-types", null).getBody();
        return rows.stream().map(row -> String.valueOf(row.get("name"))).toList();
    }

    private Long typeId(String admin, String code) {
        List<Map> rows = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/node-types", null).getBody();
        return rows.stream()
                .filter(row -> code.equals(row.get("code")))
                .map(row -> ((Number) row.get("id")).longValue())
                .findFirst()
                .orElseThrow();
    }

    private Map<String, Object> force(String token, String name) {
        Long themeId = id(created(call(token, HttpMethod.POST, "/api/v1/themes",
                Map.of("name", "Theme " + name, "configJson", Map.of("mode", "dark")))));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("themeId", themeId);
        body.put("colour", "#112233");
        return body;
    }

    private static Long id(Map body) {
        return ((Number) body.get("id")).longValue();
    }

    private static Map created(ResponseEntity<Object> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return (Map) response.getBody();
    }

    private String token(String name, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/auth/login",
                new HttpEntity<>(Map.of("name", name, "password", password), headers), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("token");
    }

    private ResponseEntity<Object> call(String token, HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), Object.class);
    }
}
