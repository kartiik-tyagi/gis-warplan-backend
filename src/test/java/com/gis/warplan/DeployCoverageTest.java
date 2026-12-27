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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:deploycoverage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class DeployCoverageTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void previewDrawsCirclesWhenNoDemIsConfigured() {
        String admin = token("APEX", "123");
        Long radarType = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/radar-type",
                Map.of("label", "Search-" + unique(), "active", true))));
        Long band = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/radar-frequency-band",
                Map.of("label", "S-" + unique(), "active", true))));
        Long sideId = id(created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Deploy " + unique()))));
        ensureOrbat(admin, sideId);

        Map orbat = (Map) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null).getBody();
        Map<String, Object> radar = new LinkedHashMap<>();
        radar.put("id", "radar-1");
        radar.put("name", "Rohini");
        radar.put("quantity", 2);
        radar.put("radarTypeId", radarType);
        radar.put("frequencyBandId", band);
        radar.put("maxRangeM", 40000);
        radar.put("maxHeightM", 18000);
        radar.put("antennaHeightM", 12);
        Map<String, Object> sagw = new LinkedHashMap<>();
        sagw.put("id", "sagw-1");
        sagw.put("name", "Akash");
        sagw.put("quantity", 4);
        sagw.put("detectionRangeM", 30000);
        sagw.put("engageRangeM", 25000);
        sagw.put("killRangeM", 18000);
        sagw.put("antennaHeightM", 8);
        Map<String, Object> misc = new LinkedHashMap<>();
        misc.put("lrv", List.of());
        misc.put("radars", List.of(radar));
        misc.put("sagw", List.of(sagw));
        misc.put("uav", List.of());
        misc.put("ucav", List.of());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("std", Map.of("misc", misc));
        ResponseEntity<Object> saved = call(admin, HttpMethod.PUT, "/api/v1/sides/" + sideId + "/standard-orbat",
                Map.of("metadata", metadata, "version", ((Number) orbat.get("version")).longValue()));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map catalogues = (Map) call(admin, HttpMethod.GET, "/api/v1/deploy/catalogues?sideId=" + sideId, null).getBody();
        assertThat((List) catalogues.get("radars")).hasSize(1);
        assertThat((List) catalogues.get("sagw")).hasSize(1);

        Map radarPreview = (Map) call(admin, HttpMethod.POST, "/api/v1/deploy/coverage", Map.of(
                "kind", "radar",
                "sideId", sideId,
                "catalogueId", "radar-1",
                "latitude", 28.6,
                "longitude", 77.2)).getBody();
        assertThat(radarPreview.get("mode")).isEqualTo("circle");
        assertThat((List) radarPreview.get("rings")).hasSize(1);
        assertThat((List) radarPreview.get("clearRings")).hasSize(1);
        assertThat(((Number) radarPreview.get("antennaHeightM")).doubleValue()).isEqualTo(12d);

        Map sagwPreview = (Map) call(admin, HttpMethod.POST, "/api/v1/deploy/coverage", Map.of(
                "kind", "sagw",
                "sideId", sideId,
                "catalogueId", "sagw-1",
                "latitude", 28.61,
                "longitude", 77.21)).getBody();
        assertThat(sagwPreview.get("mode")).isEqualTo("circle");
        assertThat((List) sagwPreview.get("rings")).hasSize(3);
        assertThat((List) sagwPreview.get("clearRings")).hasSize(3);
        assertThat(radarPreview.containsKey("targetHeightM")).isFalse();
        assertThat(sagwPreview.containsKey("targetHeightM")).isFalse();
    }

    private void ensureOrbat(String token, Long sideId) {
        ResponseEntity<Object> loaded = call(token, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null);
        if (loaded.getStatusCode() == HttpStatus.NOT_FOUND) {
            call(token, HttpMethod.POST, "/api/v1/sides/" + sideId + "/standard-orbat", null);
        }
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

    private String token(String name, String password) {
        ResponseEntity<Map> login = rest.postForEntity("/api/v1/auth/login",
                Map.of("name", name, "password", password), Map.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("token");
    }

    private ResponseEntity<Object> call(String token, HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, method, new HttpEntity<>(body, headers), Object.class);
    }

    private static ResponseEntity<Object> created(ResponseEntity<Object> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return response;
    }

    private static Long id(ResponseEntity<Object> response) {
        return ((Number) ((Map) response.getBody()).get("id")).longValue();
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
