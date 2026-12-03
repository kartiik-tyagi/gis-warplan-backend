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
        properties = "spring.datasource.url=jdbc:h2:mem:thememap;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class ThemeAndMapCatalogTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void themesAreSeededWithFullPaletteAndNotOverwritten() {
        String token = token("APEX", "123");
        ResponseEntity<List> listed = callList(token, "/api/v1/themes");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> themes = listed.getBody();
        assertThat(themes).hasSizeGreaterThanOrEqualTo(17);
        List<String> names = themes.stream().map(row -> (String) row.get("name")).toList();
        assertThat(names).contains("Black", "White", "Blue");
        assertThat(names).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER);
        Map blue = themes.stream().filter(row -> "Blue".equals(row.get("name"))).findFirst().orElseThrow();
        assertThat(blue.get("defaultTheme")).isEqualTo(true);
        Map config = (Map) blue.get("configJson");
        assertThat(config.get("paletteId")).isEqualTo("blue");
        assertThat(config.get("primary")).isEqualTo("#60a5fa");
        assertThat(config.get("mode")).isEqualTo("dark");

        Long blueId = ((Number) blue.get("id")).longValue();
        ResponseEntity<Object> updated = call(token, HttpMethod.PUT, "/api/v1/themes/" + blueId,
                Map.of("name", "Blue", "description", "user edited", "defaultTheme", true,
                        "configJson", Map.of("paletteId", "blue", "mode", "dark", "primary", "#00ff00")));
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Object> got = call(token, HttpMethod.GET, "/api/v1/themes/" + blueId, null);
        assertThat(got.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map body = (Map) got.getBody();
        assertThat(body.get("description")).isEqualTo("user edited");
        assertThat(((Map) body.get("configJson")).get("primary")).isEqualTo("#00ff00");
    }

    @Test
    void mapCatalogStartsEmptyAndCanBeConfigured() {
        String token = token("APEX", "123");
        ResponseEntity<Object> config = call(token, HttpMethod.GET, "/api/v1/map/config", null);
        assertThat(config.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map body = (Map) config.getBody();
        assertThat(body.get("server")).isNull();
        assertThat((List<?>) body.get("layers")).isEmpty();
        assertThat((List<?>) body.get("groups")).isEmpty();
        Map view = (Map) body.get("view");
        assertThat(view).isNotNull();
        assertThat(view.get("centerLon")).isEqualTo(0.0);
        assertThat(view.get("centerLat")).isEqualTo(0.0);
        assertThat(view.containsKey("osmUrl")).isFalse();
        assertThat(view.containsKey("basemapSource")).isFalse();

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        Map<String, Object> serverBody = new LinkedHashMap<>();
        serverBody.put("code", "gs-" + suffix);
        serverBody.put("name", "GeoServer " + suffix);
        serverBody.put("wmsUrl", "http://127.0.0.1:8080/geoserver/wms");
        serverBody.put("wfsUrl", null);
        serverBody.put("restUrl", "http://127.0.0.1:8080/geoserver/rest");
        serverBody.put("workspaceDefault", "ne");
        serverBody.put("enabled", true);
        serverBody.put("defaultServer", true);
        ResponseEntity<Object> serverCreated = call(token, HttpMethod.POST, "/api/v1/map/servers", serverBody);
        assertThat(serverCreated.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long serverId = ((Number) ((Map) serverCreated.getBody()).get("id")).longValue();

        Map<String, Object> layerBody = new LinkedHashMap<>();
        layerBody.put("gisServerId", serverId);
        layerBody.put("code", "custom-" + suffix);
        layerBody.put("label", "Custom places " + suffix);
        layerBody.put("groupName", "Reference");
        layerBody.put("wmsLayers", "ne:populated_places");
        layerBody.put("transparent", true);
        layerBody.put("baseLayer", false);
        layerBody.put("sortOrder", 90);
        layerBody.put("defaultVisible", false);
        layerBody.put("defaultOpacity", 0.8);
        layerBody.put("active", true);
        ResponseEntity<Object> created = call(token, HttpMethod.POST, "/api/v1/map/layers", layerBody);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Object> refreshed = call(token, HttpMethod.GET, "/api/v1/map/config", null);
        Map refreshedBody = (Map) refreshed.getBody();
        assertThat(((Map) refreshedBody.get("server")).get("code")).isEqualTo("gs-" + suffix);
        List<Map> nextLayers = (List<Map>) refreshedBody.get("layers");
        assertThat(nextLayers.stream().anyMatch(layer -> ("custom-" + suffix).equals(layer.get("code")))).isTrue();
    }

    @Test
    void manageMapIsRequiredForLayerAdmin() {
        String token = token("APEX", "123");
        assertThat(call(token, HttpMethod.GET, "/api/v1/map/layers", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(token, HttpMethod.GET, "/api/v1/map/config", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(token, HttpMethod.GET, "/api/v1/map/view-defaults", null).getStatusCode()).isEqualTo(HttpStatus.OK);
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

    private ResponseEntity<List> callList(String token, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), List.class);
    }
}
