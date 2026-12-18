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
        properties = "spring.datasource.url=jdbc:h2:mem:misccatalogue;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class MiscCatalogueTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void cataloguePutRejectsEveryInvalidFieldAndStoresMetresAndMetresPerSecond() {
        String admin = token("APEX", "123");
        Long sideId = id(created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Misc " + unique()))));
        ensureOrbat(admin, sideId);

        Long profileId = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", "Cruise-" + unique(), "active", true, "sideId", sideId))));
        Long explosiveId = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/lrv-explosive-type",
                Map.of("label", "HE-" + unique(), "active", true))));
        Long launchPlatformId = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/launch-platform",
                Map.of("label", "TEL-" + unique(), "active", true))));
        Long uavTypeId = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/uav-type",
                Map.of("label", "ISR-" + unique(), "active", true))));
        Long ucavTypeId = id(created(call(admin, HttpMethod.POST, "/api/v1/enums/ucav-type",
                Map.of("label", "Strike-" + unique(), "active", true))));

        Map orbat = (Map) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null).getBody();
        long version = ((Number) orbat.get("version")).longValue();
        Map<String, Object> metadata = metadataOf(orbat);

        Map<String, Object> invalidLrv = new LinkedHashMap<>();
        invalidLrv.put("id", "lrv-1");
        invalidLrv.put("name", "");
        invalidLrv.put("quantity", -1);
        Map<String, Object> invalidMisc = new LinkedHashMap<>();
        invalidMisc.put("lrv", List.of(invalidLrv));
        invalidMisc.put("radars", List.of());
        invalidMisc.put("sagw", List.of());
        invalidMisc.put("uav", List.of());
        invalidMisc.put("ucav", List.of());
        putMisc(metadata, invalidMisc);

        ResponseEntity<Object> rejected = call(admin, HttpMethod.PUT, "/api/v1/sides/" + sideId + "/standard-orbat",
                Map.of("metadata", metadata, "version", version));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, String> fieldErrors = (Map<String, String>) ((Map<?, ?>) rejected.getBody()).get("fieldErrors");
        assertThat(fieldErrors).containsKeys("lrv.0.name", "lrv.0.quantity", "lrv.0.typeId", "lrv.0.explosiveTypeId",
                "lrv.0.launchPlatformId");

        Map<String, Object> lrv = new LinkedHashMap<>();
        lrv.put("id", "lrv-1");
        lrv.put("name", "Harop");
        lrv.put("quantity", 4);
        lrv.put("typeId", profileId);
        lrv.put("explosiveTypeId", explosiveId);
        lrv.put("launchPlatformId", launchPlatformId);
        lrv.put("rangeM", 150000);
        lrv.put("payload", 23);
        lrv.put("speedMps", 50);
        lrv.put("speedUnit", "KMH");

        Map<String, Object> uav = new LinkedHashMap<>();
        uav.put("id", "uav-1");
        uav.put("name", "Searcher");
        uav.put("quantity", 2);
        uav.put("typeId", uavTypeId);
        uav.put("maxSpeedMps", 55);
        uav.put("speedUnit", "KNOT");
        uav.put("rangeM", 250000);
        uav.put("sensorRangeM", 40000);

        Map<String, Object> ucav = new LinkedHashMap<>();
        ucav.put("id", "ucav-1");
        ucav.put("name", "Heron TP");
        ucav.put("quantity", 1);
        ucav.put("typeId", ucavTypeId);
        ucav.put("explosiveTypeId", explosiveId);
        ucav.put("maxSpeedMps", 60);
        ucav.put("speedUnit", "MACH");
        ucav.put("combatRangeM", 300000);
        ucav.put("payload", 120);
        ucav.put("sensorRangeM", 50000);

        Map<String, Object> sagw = new LinkedHashMap<>();
        sagw.put("id", "sagw-1");
        sagw.put("name", "Akash");
        sagw.put("quantity", 6);
        sagw.put("engageRangeM", 25000);

        Map<String, Object> validMisc = new LinkedHashMap<>();
        validMisc.put("lrv", List.of(lrv));
        validMisc.put("radars", List.of());
        validMisc.put("sagw", List.of(sagw));
        validMisc.put("uav", List.of(uav));
        validMisc.put("ucav", List.of(ucav));
        putMisc(metadata, validMisc);

        ResponseEntity<Object> saved = call(admin, HttpMethod.PUT, "/api/v1/sides/" + sideId + "/standard-orbat",
                Map.of("metadata", metadata, "version", version));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map savedMisc = miscOf((Map) saved.getBody());
        Map savedLrv = (Map) ((List) savedMisc.get("lrv")).get(0);
        assertThat(((Number) savedLrv.get("rangeM")).doubleValue()).isEqualTo(150000d);
        assertThat(((Number) savedLrv.get("speedMps")).doubleValue()).isEqualTo(50d);
        assertThat(savedLrv.get("speedUnit")).isEqualTo("KMH");
        assertThat(((Number) savedLrv.get("quantity")).intValue()).isEqualTo(4);
        assertThat(((Number) savedLrv.get("payload")).doubleValue()).isEqualTo(23d);
        assertThat(((Number) savedLrv.get("launchPlatformId")).longValue()).isEqualTo(launchPlatformId);
        Map savedUcav = (Map) ((List) savedMisc.get("ucav")).get(0);
        assertThat(((Number) savedUcav.get("explosiveTypeId")).longValue()).isEqualTo(explosiveId);
        assertThat(((Number) savedUcav.get("payload")).doubleValue()).isEqualTo(120d);
        Map savedSagw = (Map) ((List) savedMisc.get("sagw")).get(0);
        assertThat(((Number) savedSagw.get("engageRangeM")).doubleValue()).isEqualTo(25000d);

        List<Map> lists = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/enums", null).getBody();
        assertThat(label(lists, "lrv-type")).isEqualTo("Flight Profile");
        assertThat(label(lists, "lrv-explosive-type")).isEqualTo("Explosive Type");
        assertThat(label(lists, "launch-platform")).isEqualTo("Launch Platform");
        assertThat(lists.stream().filter(row -> "launch-platform".equals(row.get("key"))).findFirst().orElseThrow()
                .get("sideSpecific")).isEqualTo(false);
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

    private static Map<String, Object> metadataOf(Map orbat) {
        Object metadata = orbat.get("metadata");
        if (metadata instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static void putMisc(Map<String, Object> metadata, Map<String, Object> misc) {
        Map<String, Object> std = metadata.get("std") instanceof Map<?, ?> current
                ? new LinkedHashMap<>((Map<String, Object>) current)
                : new LinkedHashMap<>();
        std.put("misc", misc);
        metadata.put("std", std);
    }

    @SuppressWarnings("unchecked")
    private static Map miscOf(Map orbat) {
        Map metadata = (Map) orbat.get("metadata");
        Map std = (Map) metadata.get("std");
        return (Map) std.get("misc");
    }

    private static String label(List<Map> lists, String key) {
        return String.valueOf(lists.stream().filter(row -> key.equals(row.get("key"))).findFirst().orElseThrow().get("label"));
    }

    private static Map created(ResponseEntity<Object> response) {
        assertThat(response.getStatusCode()).isIn(HttpStatus.OK, HttpStatus.CREATED);
        return (Map) response.getBody();
    }

    private static Long id(Map row) {
        return ((Number) row.get("id")).longValue();
    }

    private String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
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
}
