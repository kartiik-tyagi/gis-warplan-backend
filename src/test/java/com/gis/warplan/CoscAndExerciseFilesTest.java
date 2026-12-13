package com.gis.warplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.RoleCodes;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.RoleRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:coscfiles;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class CoscAndExerciseFilesTest {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private RoleRepository roles;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void scenarioMultiFileEndpointsWork() {
        String admin = token("APEX", "123");
        ResponseEntity<Map> scenario = rest.exchange("/api/v1/scenarios", HttpMethod.POST,
                json(admin, Map.of("name", "Files-" + unique())), Map.class);
        assertThat(scenario.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long scenarioId = ((Number) scenario.getBody().get("id")).longValue();

        uploadFile(admin, "/api/v1/scenarios/" + scenarioId + "/files", "one.txt", "hello".getBytes());
        uploadFile(admin, "/api/v1/scenarios/" + scenarioId + "/files", "two.txt", "world".getBytes());

        ResponseEntity<List> listed = rest.exchange("/api/v1/scenarios/" + scenarioId + "/files", HttpMethod.GET,
                bearer(admin), List.class);
        assertThat(listed.getBody()).hasSize(2);

        Object fileId = ((Map) listed.getBody().get(0)).get("id");
        rest.exchange("/api/v1/scenarios/" + scenarioId + "/files/" + fileId, HttpMethod.DELETE, bearer(admin), Void.class);

        ResponseEntity<List> afterDelete = rest.exchange("/api/v1/scenarios/" + scenarioId + "/files", HttpMethod.GET,
                bearer(admin), List.class);
        assertThat(afterDelete.getBody()).hasSize(1);
    }

    @Test
    void coscAndTheatreCommanderRolesAreSeeded() {
        assertThat(roles.findByCode(RoleCodes.COSC)).isPresent();
        assertThat(roles.findByCode(RoleCodes.THEATRE_COMMANDER)).isPresent();
        assertThat(roles.findByCode(RoleCodes.THEATRE_COMMANDER).orElseThrow().getFunctionalityIds()).isNotEmpty();
    }

    @Test
    void meReportsActiveScenarioAndCoscCanListGames() {
        String admin = token("APEX", "123");
        ResponseEntity<Map> scenario = rest.exchange("/api/v1/scenarios", HttpMethod.POST,
                json(admin, Map.of("name", "Active-" + unique())), Map.class);
        assertThat(scenario.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long scenarioId = ((Number) scenario.getBody().get("id")).longValue();
        rest.exchange("/api/v1/scenarios/" + scenarioId + "/activate", HttpMethod.POST, bearer(admin), Void.class);

        ResponseEntity<Map> game = rest.exchange("/api/v1/scenarios/" + scenarioId + "/games", HttpMethod.POST,
                json(admin, Map.of("name", "Game-" + unique())), Map.class);
        assertThat(game.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> me = rest.exchange("/api/v1/auth/me", HttpMethod.GET, bearer(admin), Map.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) me.getBody().get("activeScenarioId")).longValue()).isEqualTo(scenarioId);

        String coscName = "cosc-" + unique();
        AppUser coscUser = new AppUser();
        coscUser.setName(coscName);
        coscUser.setPasswordHash(passwordEncoder.encode("secret1"));
        coscUser.setRoleIds(List.of(roles.findByCode(RoleCodes.COSC).orElseThrow().getId()));
        coscUser.setActive(true);
        users.save(coscUser);
        String cosc = token(coscName, "secret1");
        ResponseEntity<List> games = rest.exchange("/api/v1/scenarios/" + scenarioId + "/games", HttpMethod.GET,
                bearer(cosc), List.class);
        assertThat(games.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(games.getBody()).isNotEmpty();
    }

    private void uploadFile(String token, String path, String name, byte[] bytes) {
        HttpHeaders headers = bearerHeaders(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ByteArrayResource file = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return name;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", file);
        ResponseEntity<Map> response = rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private String token(String name, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/auth/login",
                new HttpEntity<>(Map.of("name", name, "password", password), headers), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("token");
    }

    private static HttpEntity<Map<String, Object>> json(String token, Map<String, Object> body) {
        HttpHeaders headers = bearerHeaders(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    private static HttpEntity<Void> bearer(String token) {
        return new HttpEntity<>(bearerHeaders(token));
    }

    private static HttpHeaders bearerHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}