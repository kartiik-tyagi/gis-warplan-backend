package com.gis.warplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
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

import com.gis.warplan.domain.Side;
import com.gis.warplan.domain.enums.EnumCatalog;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.service.EnumCatalogService;
import com.gis.warplan.service.SideService;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:enummgmt;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class EnumCatalogTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private EnumCatalogService enums;

    @Autowired
    private SideRepository sides;

    @Test
    void listsAdvertiseAttributesAndEditsAreKept() {
        String token = token("APEX", "123");
        ResponseEntity<List> listed = callList(token, "/api/v1/enums");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> lists = listed.getBody();
        assertThat(lists).hasSize(EnumCatalog.lists().size());
        List<String> listLabels = lists.stream().map(row -> String.valueOf(row.get("label"))).toList();
        assertThat(listLabels).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER);
        for (String key : List.of("uav-type", "ucav-type", "lrv-base", "launch-platform", "air-weapon-category", "land-weapon-category",
                "naval-weapon-category")) {
            assertThat(lists.stream().anyMatch(row -> key.equals(row.get("key")))).as(key).isTrue();
        }
        Map lrvType = list(lists, "lrv-type");
        assertThat(lrvType.get("sideSpecific")).isEqualTo(true);
        assertThat(((List<Map>) lrvType.get("attributes"))).extracting(attr -> attr.get("key")).containsExactly("allowedRoleIds");
        assertThat(((List<Map>) lrvType.get("attributes")).get(0).get("type")).isEqualTo("roleIds");
        Map lrvBase = list(lists, "lrv-base");
        assertThat(lrvBase.get("sideSpecific")).isEqualTo(true);
        assertThat(((List<Map>) lrvBase.get("attributes"))).extracting(attr -> attr.get("key"))
                .containsExactly("latitude", "longitude");
        assertThat(list(lists, "land-arm-type").get("sideSpecific")).isEqualTo(true);
        Map dayNight = list(lists, "day-night");
        assertThat(dayNight.get("label")).isEqualTo("Day / Night");
        assertThat(dayNight.get("sideSpecific")).isEqualTo(false);
        assertThat((List) dayNight.get("attributes")).isEmpty();
        assertThat(dayNight).doesNotContainKey("table");
        assertThat(lists.stream().noneMatch(row -> String.valueOf(row.get("key")).startsWith("enum_"))).isTrue();

        String label = "Day-" + unique();
        ResponseEntity<Object> created = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", label, "active", true));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map body = (Map) created.getBody();
        long id = ((Number) body.get("id")).longValue();
        assertThat(body).doesNotContainKeys("code", "sortOrder");
        assertThat(body.get("label")).isEqualTo(label);

        ResponseEntity<Object> updated = call(token, HttpMethod.PUT, "/api/v1/enums/day-night/" + id,
                Map.of("label", label + " edited", "active", true));
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        enums.seedMissing();
        ResponseEntity<Object> kept = call(token, HttpMethod.GET, "/api/v1/enums/day-night/" + id, null);
        assertThat(kept.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) kept.getBody()).get("label")).isEqualTo(label + " edited");

        call(token, HttpMethod.PUT, "/api/v1/enums/day-night/" + id, Map.of("label", label + " edited", "active", false));
        ResponseEntity<List> choices = callList(token, "/api/v1/enums/day-night/choices");
        assertThat(choices.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((List<Map>) choices.getBody()).stream().noneMatch(row -> sameId(row, id))).isTrue();
        ResponseEntity<List> management = callList(token, "/api/v1/enums/day-night");
        Map hidden = ((List<Map>) management.getBody()).stream().filter(row -> sameId(row, id)).findFirst().orElseThrow();
        assertThat(hidden.get("active")).isEqualTo(false);
        call(token, HttpMethod.PUT, "/api/v1/enums/day-night/" + id, Map.of("label", label + " edited", "active", true));

        assertThat(call(token, HttpMethod.GET, "/api/v1/enums/day-night/999999999", null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(token, HttpMethod.PUT, "/api/v1/enums/day-night/999999999",
                Map.of("label", "Nobody", "active", true)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsBadWritesAndHasNoDelete() {
        String token = token("APEX", "123");
        ResponseEntity<Object> blank = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", " ", "active", true));
        assertThat(blank.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((Map) ((Map) blank.getBody()).get("fieldErrors")).get("label")).isNotNull();

        String label = "Dup-" + unique();
        ResponseEntity<Object> first = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", label, "active", true));
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = ((Number) ((Map) first.getBody()).get("id")).longValue();
        ResponseEntity<Object> duplicate = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", label.toLowerCase(), "active", true));
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Object> other = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", "Other-" + unique(), "active", true));
        long otherId = ((Number) ((Map) other.getBody()).get("id")).longValue();
        ResponseEntity<Object> rename = call(token, HttpMethod.PUT, "/api/v1/enums/day-night/" + otherId,
                Map.of("label", label, "active", true));
        assertThat(rename.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Object> self = call(token, HttpMethod.PUT, "/api/v1/enums/day-night/" + id,
                Map.of("label", label, "active", false));
        assertThat(self.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Object> withSide = call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", "Extra-" + unique(), "active", true, "sideId", 1));
        assertThat(withSide.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Object> needsSide = call(token, HttpMethod.POST, "/api/v1/enums/land-unit",
                Map.of("label", "Corps-" + unique(), "active", true));
        assertThat(needsSide.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Object> lrvNeedsSide = call(token, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", "Type-" + unique(), "active", true));
        assertThat(lrvNeedsSide.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Object> choicesNeedSide = call(token, HttpMethod.GET, "/api/v1/enums/land-unit/choices", null);
        assertThat(choicesNeedSide.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Object> choicesRejectSide = call(token, HttpMethod.GET, "/api/v1/enums/day-night/choices?sideId=1", null);
        assertThat(choicesRejectSide.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Object> removed = call(token, HttpMethod.DELETE, "/api/v1/enums/day-night/" + id, null);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);

        ResponseEntity<Object> anonymous = rest.getForEntity("/api/v1/enums", Object.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void choicesAreSortedByLabelIgnoringCase() {
        String token = token("APEX", "123");
        String suffix = unique();
        String b = "b-sort-" + suffix;
        String a = "A-sort-" + suffix;
        call(token, HttpMethod.POST, "/api/v1/enums/weather", Map.of("label", b, "active", true));
        call(token, HttpMethod.POST, "/api/v1/enums/weather", Map.of("label", a, "active", true));
        List<Map> choices = (List<Map>) callList(token, "/api/v1/enums/weather/choices").getBody();
        List<String> labels = choices.stream().map(row -> String.valueOf(row.get("label"))).toList();
        assertThat(labels.indexOf(a)).isGreaterThanOrEqualTo(0).isLessThan(labels.indexOf(b));
        List<Map> managed = (List<Map>) callList(token, "/api/v1/enums/weather").getBody();
        List<String> managedLabels = managed.stream().map(row -> String.valueOf(row.get("label"))).toList();
        assertThat(managedLabels.indexOf(a)).isGreaterThanOrEqualTo(0).isLessThan(managedLabels.indexOf(b));
    }

    @Test
    void plannerCanReadChoicesButNotManage() {
        String admin = token("APEX", "123");
        String token = coscUserToken(admin);
        assertThat(call(token, HttpMethod.GET, "/api/v1/enums", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.GET, "/api/v1/enums/day-night/choices", null).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void seedMissingDoesNotInsertOrRemove() {
        String token = token("APEX", "123");
        Side side = country("Seed-" + unique());
        String label = "Keep-" + unique();
        ResponseEntity<Object> created = call(token, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", label, "active", true, "sideId", side.getId()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = ((Number) ((Map) created.getBody()).get("id")).longValue();
        enums.seedMissing();
        ResponseEntity<Object> kept = call(token, HttpMethod.GET, "/api/v1/enums/lrv-type/" + id, null);
        assertThat(kept.getStatusCode()).isEqualTo(HttpStatus.OK);
        // Omitting allowedRoleIds grants every role so dropdown-created types are usable.
        assertThat(((List) ((Map) kept.getBody()).get("allowedRoleIds"))).isNotEmpty();
        ResponseEntity<List> dayNight = callList(token, "/api/v1/enums/day-night");
        assertThat(((List<Map>) dayNight.getBody()).stream().noneMatch(row -> "Night".equals(row.get("label")))).isTrue();
    }

    @Test
    void lrvTypeChoicesAreFilteredByAllowedRoles() {
        String admin = token("APEX", "123");
        Side side = country("Lrv-" + unique());
        long plannerId = coscRoleId(admin);

        String allowedLabel = "Allowed-" + unique();
        String hiddenLabel = "Hidden-" + unique();
        String noneLabel = "None-" + unique();
        ResponseEntity<Object> allowed = call(admin, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", allowedLabel, "active", true, "sideId", side.getId(), "allowedRoleIds", List.of(plannerId)));
        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(((List<Number>) ((Map) allowed.getBody()).get("allowedRoleIds")).stream().map(Number::longValue).toList())
                .containsExactly(plannerId);
        long hiddenRole = ((List<Map>) callList(admin, "/api/v1/roles").getBody()).stream()
                .filter(row -> !"COSC".equals(row.get("name")))
                .map(row -> ((Number) row.get("id")).longValue())
                .findFirst().orElseThrow();
        assertThat(call(admin, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", hiddenLabel, "active", true, "sideId", side.getId(), "allowedRoleIds", List.of(hiddenRole)))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", noneLabel, "active", true, "sideId", side.getId(), "allowedRoleIds", List.of()))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Object> unknownRole = call(admin, HttpMethod.POST, "/api/v1/enums/lrv-type",
                Map.of("label", "Bad-" + unique(), "active", true, "sideId", side.getId(),
                        "allowedRoleIds", List.of(987654321L)));
        assertThat(unknownRole.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String planner = coscUserToken(admin);
        List<Map> plannerChoices = (List<Map>) callList(planner, "/api/v1/enums/lrv-type/choices?sideId=" + side.getId()).getBody();
        assertThat(plannerChoices).extracting(row -> row.get("label")).containsExactly(allowedLabel);

        List<Map> adminChoices = (List<Map>) callList(admin, "/api/v1/enums/lrv-type/choices?sideId=" + side.getId()).getBody();
        assertThat(adminChoices).extracting(row -> row.get("label"))
                .containsExactlyInAnyOrder(allowedLabel, hiddenLabel, noneLabel);
    }

    @Test
    void lrvBaseRequiresValidCoordinates() {
        String token = token("APEX", "123");
        Side side = country("Base-" + unique());
        Map<String, Object> valid = new HashMap<>(Map.of("label", "Base-" + unique(), "active", true, "sideId", side.getId(),
                "latitude", 28.6, "longitude", 77.2));
        ResponseEntity<Object> created = call(token, HttpMethod.POST, "/api/v1/enums/lrv-base", valid);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map body = (Map) created.getBody();
        assertThat(((Number) body.get("latitude")).doubleValue()).isEqualTo(28.6);
        assertThat(((Number) body.get("longitude")).doubleValue()).isEqualTo(77.2);

        Map<String, Object> badLat = new HashMap<>(valid);
        badLat.put("label", "Bad-" + unique());
        badLat.put("latitude", 91);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/lrv-base", badLat).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> badLon = new HashMap<>(valid);
        badLon.put("label", "Bad-" + unique());
        badLon.put("longitude", -181);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/lrv-base", badLon).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> missing = new HashMap<>(valid);
        missing.put("label", "Bad-" + unique());
        missing.remove("latitude");
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/lrv-base", missing).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void sideRowsWaitForOneCountrySideAndBlockDelete() {
        String token = token("APEX", "123");
        String name = "Blue-" + unique();
        Side first = country(name);
        Side second = country(name);
        enums.seedMissing();
        ResponseEntity<List> skipped = callList(token, "/api/v1/enums/land-unit");
        assertThat(((List<Map>) skipped.getBody()).stream().noneMatch(row -> "Corps".equals(row.get("label")))).isTrue();

        sides.delete(second);
        enums.seedMissing();
        ResponseEntity<List> stillEmpty = callList(token, "/api/v1/enums/land-unit");
        assertThat(((List<Map>) stillEmpty.getBody()).stream().noneMatch(row -> "Corps".equals(row.get("label")))).isTrue();

        String label = "Corps-" + unique();
        ResponseEntity<Object> created = call(token, HttpMethod.POST, "/api/v1/enums/land-unit",
                Map.of("label", label, "active", true, "sideId", first.getId()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        ResponseEntity<List> seeded = callList(token, "/api/v1/enums/land-unit");
        Map corps = ((List<Map>) seeded.getBody()).stream().filter(row -> label.equals(row.get("label"))).findFirst().orElseThrow();
        assertThat(((Number) corps.get("sideId")).longValue()).isEqualTo(first.getId());
        assertThat(corps.get("sideName")).isEqualTo(name);

        ResponseEntity<Object> blocked = call(token, HttpMethod.DELETE, "/api/v1/sides/" + first.getId(), null);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(((Map) blocked.getBody()).get("message").toString()).contains("enum");

        Side green = country("Green-" + unique());
        ResponseEntity<Object> removed = call(token, HttpMethod.DELETE, "/api/v1/sides/" + green.getId(), null);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void sameLabelIsAllowedOnAnotherSide() {
        String token = token("APEX", "123");
        Side one = country("One-" + unique());
        Side two = country("Two-" + unique());
        String label = "Armour-" + unique();
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/land-arm-type",
                Map.of("label", label, "active", true, "sideId", one.getId())).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/land-arm-type",
                Map.of("label", label, "active", true, "sideId", two.getId())).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/land-arm-type",
                Map.of("label", label, "active", true, "sideId", one.getId())).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    private long coscRoleId(String admin) {
        ResponseEntity<List> roles = callList(admin, "/api/v1/roles");
        Map cosc = ((List<Map>) roles.getBody()).stream().filter(row -> "COSC".equals(row.get("code"))).findFirst()
                .orElseThrow();
        return ((Number) cosc.get("id")).longValue();
    }

    private String coscUserToken(String admin) {
        long coscId = coscRoleId(admin);
        ResponseEntity<List> themes = callList(admin, "/api/v1/themes");
        Map free = ((List<Map>) themes.getBody()).stream().filter(row -> "FREE".equals(row.get("holderKind"))).findFirst().orElseThrow();
        String name = "cosc-" + unique();
        ResponseEntity<Object> created = call(admin, HttpMethod.POST, "/api/v1/users",
                Map.of("name", name, "password", "secret", "roleIds", List.of(coscId),
                        "themeId", ((Number) free.get("id")).longValue()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return token(name, "secret");
    }

    private Map list(List<Map> lists, String key) {
        return lists.stream().filter(row -> key.equals(row.get("key"))).findFirst().orElseThrow();
    }

    private boolean sameId(Map row, long id) {
        return ((Number) row.get("id")).longValue() == id;
    }

    private String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private Side country(String name) {
        Side side = new Side();
        side.setName(name);
        side.setKind(SideService.KIND_SIDE);
        return sides.save(side);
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
