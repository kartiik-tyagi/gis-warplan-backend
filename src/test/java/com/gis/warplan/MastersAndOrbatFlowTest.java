package com.gis.warplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.RoleCodes;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.RoleRepository;

/** Own in-memory database so created masters do not disturb the seed assertions of other tests. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:mastersflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@SuppressWarnings({"unchecked", "rawtypes"})
class MastersAndOrbatFlowTest {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private RoleRepository roles;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private NodeTypeRepository nodeTypeRows;

    private Long openLevelId;
    private Long sideLevelId;
    private Long allianceLevelId;
    private Long deepLevelId;

    @Test
    void apexLoginStillWorksAndReportsCanWork() {
        ResponseEntity<Map> ok = login("APEX", "123");
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map me = (Map) ok.getBody().get("me");
        assertThat(me.get("canWork")).isEqualTo(true);
        assertThat(login("APEX", "bad").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void countrySideKeepsUniqueRealWorldCountry() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        Map<String, Object> firstBody = force(admin, "India Force " + suffix);
        firstBody.put("country", "INDIA");
        Map first = created(call(admin, HttpMethod.POST, "/api/v1/sides", firstBody));
        assertThat(first.get("country")).isEqualTo("INDIA");
        assertThat(first.get("countryLabel")).isEqualTo("India");

        Map<String, Object> clash = force(admin, "Other India " + suffix);
        clash.put("country", "INDIA");
        assertThat(call(admin, HttpMethod.POST, "/api/v1/sides", clash).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Map<String, Object> secondBody = force(admin, "Japan Force " + suffix);
        secondBody.put("country", "JAPAN");
        Map second = created(call(admin, HttpMethod.POST, "/api/v1/sides", secondBody));
        assertThat(second.get("country")).isEqualTo("JAPAN");
    }

    @Test
    void sideStandardOrbatMarkUserScenarioGameAndAllianceFlow() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        ensureRootNodeTypes(admin);

        Map alpha = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Alpha " + suffix)));
        Map bravo = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Bravo " + suffix)));
        Long alphaId = id(alpha);
        Long bravoId = id(bravo);
        assertThat(alpha.get("kind")).isEqualTo("side");
        assertThat(alpha.get("themeId")).isNotNull();
        assertThat(call(admin, HttpMethod.POST, "/api/v1/sides",
                Map.of("name", "Other " + suffix, "themeId", alpha.get("themeId"))).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/sides", Map.of("name", "Alpha " + suffix)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Map nodeType = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("BRIGADE" + suffix.toUpperCase(), "Brigade", null)));

        // the force and its root are created together; a second create returns the same tree
        ResponseEntity<Object> createdOrbat = call(admin, HttpMethod.GET, "/api/v1/sides/" + alphaId + "/standard-orbat", null);
        assertThat(createdOrbat.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map orbat = (Map) createdOrbat.getBody();
        assertThat(call(admin, HttpMethod.POST, "/api/v1/sides/" + alphaId + "/standard-orbat", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        List<Map> nodes = (List<Map>) ((Map) orbat.get("orbatJson")).get("nodes");
        assertThat(nodes).hasSize(1);
        String rootId = (String) nodes.get(0).get("id");
        assertThat(nodes.get(0).get("parentId")).isNull();
        assertThat(nodes.get(0).get("name")).isEqualTo("Alpha " + suffix);
        assertThat(((Number) nodes.get(0).get("homeSideId")).longValue()).isEqualTo(alphaId);

        String childId = UUID.randomUUID().toString();
        List<Map> edited = new ArrayList<>(nodes);
        edited.add(node(childId, rootId, id(nodeType), alphaId, "1 Brigade"));
        Long version = ((Number) orbat.get("version")).longValue();
        ResponseEntity<Object> saved = call(admin, HttpMethod.PUT, "/api/v1/sides/" + alphaId + "/standard-orbat",
                Map.of("orbatJson", Map.of("nodes", edited), "version", version));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) ((Map) saved.getBody()).get("version")).longValue()).isGreaterThan(version);

        // stale version, broken structure
        assertThat(call(admin, HttpMethod.PUT, "/api/v1/sides/" + alphaId + "/standard-orbat",
                Map.of("orbatJson", Map.of("nodes", edited), "version", version)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        Long current = ((Number) ((Map) saved.getBody()).get("version")).longValue();
        List<Map> orphan = new ArrayList<>(edited);
        orphan.add(node(UUID.randomUUID().toString(), "missing-parent", null, alphaId, "Orphan"));
        assertThat(call(admin, HttpMethod.PUT, "/api/v1/sides/" + alphaId + "/standard-orbat",
                Map.of("orbatJson", Map.of("nodes", orphan), "version", current)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(admin, HttpMethod.PUT, "/api/v1/sides/" + alphaId + "/standard-orbat",
                Map.of("orbatJson", Map.of("units", List.of()), "version", current)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        Long orbatId = id(orbat);
        Long commanderRole = roles.findByCode(RoleCodes.COSC).orElseThrow().getId();

        // mark the child node as a user
        ResponseEntity<Object> marked = call(admin, HttpMethod.POST, "/api/v1/users/mark-from-node",
                Map.of("standardOrbatId", orbatId, "standardNodeId", childId, "name", "cmd" + suffix,
                        "password", "secret1", "roleIds", List.of(commanderRole)));
        assertThat(marked.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map markedUser = (Map) marked.getBody();
        assertThat(markedUser).doesNotContainKey("passwordHash");
        assertThat(markedUser.get("standardNodeId")).isEqualTo(childId);
        assertThat(markedUser.get("active")).isEqualTo(false);
        assertThat(((Number) markedUser.get("administeredSideId")).longValue()).isEqualTo(alphaId);
        AppUser stored = users.findByName("cmd" + suffix).orElseThrow();
        assertThat(stored.getStandardOrbatId()).isEqualTo(orbatId);
        assertThat(stored.getAdministeredSideId()).isEqualTo(alphaId);
        assertThat(passwordEncoder.matches("secret1", stored.getPasswordHash())).isTrue();
        assertThat(call(admin, HttpMethod.PATCH, "/api/v1/users/" + stored.getId(),
                Map.of("administeredSideId", bravoId)).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(users.findByName("cmd" + suffix).orElseThrow().getAdministeredSideId()).isEqualTo(alphaId);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/users/mark-from-node",
                Map.of("standardOrbatId", orbatId, "standardNodeId", childId, "name", "other" + suffix,
                        "password", "secret1", "roleIds", List.of(commanderRole))).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Object> renamed = call(admin, HttpMethod.PATCH, "/api/v1/users/marked",
                Map.of("standardOrbatId", orbatId, "standardNodeId", childId, "name", "cmdx" + suffix,
                        "roleIds", List.of(commanderRole)));
        assertThat(renamed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) renamed.getBody()).get("name")).isEqualTo("cmdx" + suffix);
        assertThat(call(admin, HttpMethod.PATCH, "/api/v1/users/marked",
                Map.of("standardOrbatId", orbatId, "standardNodeId", childId, "name", "cmd" + suffix,
                        "roleIds", List.of(commanderRole))).getStatusCode()).isEqualTo(HttpStatus.OK);
        Map markedAgain = (Map) call(admin, HttpMethod.GET,
                "/api/v1/users/marked?standardOrbatId=" + orbatId + "&standardNodeId=" + childId, null).getBody();
        assertThat(markedAgain.get("name")).isEqualTo("cmd" + suffix);

        // a marked user stays off the login list until their playing ORBAT's game is active
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Map loginContext = (Map) call(null, HttpMethod.GET, "/api/v1/auth/login-context", null).getBody();
        assertThat(((List<Map>) loginContext.get("activeUsers")).stream().map(user -> user.get("name")).toList())
                .doesNotContain("cmd" + suffix);
        assertThat(login("APEX", "123").getStatusCode()).isEqualTo(HttpStatus.OK);
        Map fetched = (Map) call(admin, HttpMethod.GET, "/api/v1/users/" + stored.getId(), null).getBody();
        assertThat(((Number) fetched.get("displayThemeId")).longValue())
                .isEqualTo(((Number) alpha.get("themeId")).longValue());

        // scenario, games, replica, finalize
        Map scenario = created(call(admin, HttpMethod.POST, "/api/v1/scenarios", Map.of("name", "Scn " + suffix)));
        Long scenarioId = id(scenario);
        Map game = created(call(admin, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/games",
                Map.of("name", "Game " + suffix, "moonphases", "FULL_MOON")));
        assertThat(game.get("moonphases")).isEqualTo("FULL_MOON");
        Map otherGame = created(call(admin, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/games",
                Map.of("name", "Game B " + suffix)));
        Long gameId = id(game);
        String orbats = "/api/v1/games/" + gameId + "/playing-orbats";
        ResponseEntity<Object> noOrbat = call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null);
        assertThat(noOrbat.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map) noOrbat.getBody()).get("message"))).contains("no playing ORBAT");
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/999999/playing-orbats/replica",
                Map.of("sideId", alphaId)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<Object> replica = call(admin, HttpMethod.POST, orbats + "/replica", Map.of("sideId", alphaId));
        assertThat(replica.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map playing = (Map) replica.getBody();
        assertThat(((Number) playing.get("gameId")).longValue()).isEqualTo(gameId);
        assertThat(((Number) playing.get("scenarioId")).longValue()).isEqualTo(scenarioId);
        List<Map> playingNodes = (List<Map>) ((Map) playing.get("orbatJson")).get("nodes");
        assertThat(playingNodes).hasSize(2);
        assertThat(playingNodes).allSatisfy(n -> assertThat(n.get("sourceNodeId")).isNotNull());
        assertThat(playingNodes).noneMatch(n -> n.get("id").equals(rootId) || n.get("id").equals(childId));
        assertThat(((Map) playing.get("metadata")).get("status")).isEqualTo("draft");
        ResponseEntity<Object> stillDraft = call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null);
        assertThat(stillDraft.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map) stillDraft.getBody()).get("message"))).contains("Finalize every playing ORBAT");
        ResponseEntity<Object> otherDraft = call(admin, HttpMethod.POST, "/api/v1/games/" + id(otherGame) + "/activate", null);
        assertThat(otherDraft.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(admin, HttpMethod.POST, orbats + "/replica", Map.of("sideId", alphaId)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        // the same side may have its own playing ORBAT in another game of the scenario
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + id(otherGame) + "/playing-orbats/replica",
                Map.of("sideId", alphaId)).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(((List) call(admin, HttpMethod.GET, orbats, null).getBody())).hasSize(1);
        // an ORBAT is only reachable through the game that owns it
        assertThat(call(admin, HttpMethod.GET, "/api/v1/games/" + id(otherGame) + "/playing-orbats/" + id(playing),
                null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        Long playingId = id(playing);
        Long playingVersion = ((Number) playing.get("version")).longValue();
        assertThat(call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "bogus"), "version", playingVersion)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        String playingChild = (String) playingNodes.stream()
                .filter(n -> childId.equals(n.get("sourceNodeId"))).findFirst().orElseThrow().get("id");
        List<Map> heldNodes = new ArrayList<>();
        for (Map node : playingNodes) {
            Map<String, Object> copy = new LinkedHashMap<>(node);
            if (childId.equals(copy.get("sourceNodeId"))) {
                copy.put("participationHeld", true);
            }
            heldNodes.add(copy);
        }
        ResponseEntity<Object> heldSave = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("orbatJson", Map.of("nodes", heldNodes), "metadata", Map.of("status", "draft"),
                        "version", playingVersion));
        assertThat(heldSave.getStatusCode()).isEqualTo(HttpStatus.OK);
        Long heldVersion = ((Number) ((Map) heldSave.getBody()).get("version")).longValue();
        ResponseEntity<Object> heldFinal = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "finalized"), "version", heldVersion));
        assertThat(heldFinal.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(users.findByName("cmd" + suffix).orElseThrow().isActive()).isFalse();
        assertThat(call(admin, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/activate", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<Object> heldActive = call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null);
        assertThat(heldActive.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) heldActive.getBody()).get("active")).isEqualTo(true);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        Long heldFinalVersion = ((Number) ((Map) heldFinal.getBody()).get("version")).longValue();
        ResponseEntity<Object> reopenedHold = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "draft"), "version", heldFinalVersion));
        assertThat(reopenedHold.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) call(admin, HttpMethod.GET, "/api/v1/games/" + gameId, null).getBody()).get("active"))
                .isEqualTo(true);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        List<Map> releasedNodes = new ArrayList<>();
        for (Map node : heldNodes) {
            Map<String, Object> copy = new LinkedHashMap<>(node);
            copy.put("participationHeld", false);
            releasedNodes.add(copy);
        }
        Long reopenHoldVersion = ((Number) ((Map) reopenedHold.getBody()).get("version")).longValue();
        ResponseEntity<Object> released = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("orbatJson", Map.of("nodes", releasedNodes), "metadata", Map.of("status", "draft"),
                        "version", reopenHoldVersion));
        assertThat(released.getStatusCode()).isEqualTo(HttpStatus.OK);
        Long releasedVersion = ((Number) ((Map) released.getBody()).get("version")).longValue();
        ResponseEntity<Object> finalized = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "finalized"), "version", releasedVersion));
        assertThat(finalized.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map releasedLogin = (Map) login("cmd" + suffix, "secret1").getBody().get("me");
        assertThat(releasedLogin.get("canWork")).isEqualTo(true);

        ResponseEntity<Object> activated = call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null);
        assertThat(((Map) activated.getBody()).get("active")).isEqualTo(true);
        List<Map> games = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/scenarios/" + scenarioId + "/games", null)
                .getBody();
        assertThat(games.stream().filter(g -> Boolean.TRUE.equals(g.get("active")))).hasSize(1);
        assertThat(call(admin, HttpMethod.DELETE, "/api/v1/games/" + gameId, null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Map works = (Map) login("cmd" + suffix, "secret1").getBody().get("me");
        assertThat(works.get("canWork")).isEqualTo(true);
        assertThat(works.get("workBlockedReason")).isNull();
        assertThat(((Number) works.get("playingOrbatId")).longValue()).isEqualTo(playingId);
        assertThat(works.get("playingNodeId")).isEqualTo(playingChild);
        assertSituation(token("cmd" + suffix, "secret1"), gameId, playingId);

        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/deactivate", null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // a finalized ORBAT stays locked until it is explicitly re-edited, then must be finalized again
        Long lockedVersion = ((Number) ((Map) finalized.getBody()).get("version")).longValue();
        assertThat(call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("orbatJson", playing.get("orbatJson"), "version", lockedVersion)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Object> reopened = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "draft"), "version", lockedVersion));
        assertThat(reopened.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) ((Map) reopened.getBody()).get("metadata")).get("status")).isEqualTo("draft");
        assertThat(((Map) call(admin, HttpMethod.GET, "/api/v1/games/" + gameId, null).getBody()).get("active"))
                .isEqualTo(true);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Map hidden = (Map) call(admin, HttpMethod.GET, "/api/v1/situation", null).getBody();
        assertThat(((Number) hidden.get("gameId")).longValue()).isEqualTo(gameId);
        assertThat((List) hidden.get("orbats")).isEmpty();
        assertThat(call(null, HttpMethod.GET, "/api/v1/situation", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Long draftVersion = ((Number) ((Map) reopened.getBody()).get("version")).longValue();
        ResponseEntity<Object> again = call(admin, HttpMethod.PUT, orbats + "/" + playingId,
                Map.of("metadata", Map.of("status", "finalized"), "version", draftVersion));
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map resumed = (Map) login("cmd" + suffix, "secret1").getBody().get("me");
        assertThat(resumed.get("canWork")).isEqualTo(true);
        assertThat(resumed.get("playingNodeId")).isEqualTo(playingChild);
        assertSituation(token("cmd" + suffix, "secret1"), gameId, playingId);
        Map apexPicture = (Map) call(admin, HttpMethod.GET, "/api/v1/situation", null).getBody();
        assertThat(idsOf(apexPicture)).contains(playingId);

        // second scenario takes over as the only active one
        Map second = created(call(admin, HttpMethod.POST, "/api/v1/scenarios", Map.of("name", "Scn2 " + suffix)));
        call(admin, HttpMethod.POST, "/api/v1/scenarios/" + id(second) + "/activate", null);
        List<Map> allScenarios = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/scenarios", null).getBody();
        assertThat(allScenarios.stream().filter(s -> Boolean.TRUE.equals(s.get("active")))).hasSize(1);
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // rich HTML narrative persists; deactivate clears every active scenario and game
        String boldIdea = "<p>Advance on <strong>Hill 42</strong></p>";
        ResponseEntity<Object> rich = call(admin, HttpMethod.PUT, "/api/v1/scenarios/" + scenarioId,
                Map.of("name", "Scn " + suffix, "generalIdea", boldIdea, "openingNarrative",
                        "<p>Opening with <em>emphasis</em></p>", "specialIdea", "<ul><li>One</li></ul>"));
        assertThat(rich.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) rich.getBody()).get("generalIdea")).isEqualTo(boldIdea);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/scenarios/deactivate", null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        List<Map> cleared = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/scenarios", null).getBody();
        assertThat(cleared.stream().filter(s -> Boolean.TRUE.equals(s.get("active")))).isEmpty();
        List<Map> clearedGames = (List<Map>) call(admin, HttpMethod.GET, "/api/v1/scenarios/" + scenarioId + "/games",
                null).getBody();
        assertThat(clearedGames.stream().filter(g -> Boolean.TRUE.equals(g.get("active")))).isEmpty();
        assertThat(login("cmd" + suffix, "secret1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(login("APEX", "123").getStatusCode()).isEqualTo(HttpStatus.OK);

        // a side already playing alone cannot join an alliance, and an alliance member cannot also play alone
        Map charlie = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Charlie " + suffix)));
        Long charlieId = id(charlie);
        call(admin, HttpMethod.POST, "/api/v1/sides/" + bravoId + "/standard-orbat", null);
        Long allianceTheme = id(created(call(admin, HttpMethod.POST, "/api/v1/themes",
                Map.of("name", "Pact theme " + suffix, "configJson", Map.of("mode", "dark")))));
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/alliances",
                Map.of("name", "Blocked " + suffix, "colour", "#aabbcc", "themeId", allianceTheme,
                        "memberSideIds", List.of(alphaId, bravoId))).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Object> alliance = call(admin, HttpMethod.POST,
                "/api/v1/games/" + gameId + "/alliances",
                Map.of("name", "Pact " + suffix, "colour", "#aabbcc", "themeId", allianceTheme,
                        "memberSideIds", List.of(bravoId, charlieId)));
        assertThat(alliance.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map allianceBody = (Map) alliance.getBody();
        assertThat(((Map) allianceBody.get("side")).get("kind")).isEqualTo("alliance");
        assertThat(((Number) ((Map) allianceBody.get("side")).get("gameId")).longValue()).isEqualTo(gameId);
        assertThat(((Number) ((Map) allianceBody.get("side")).get("scenarioId")).longValue()).isEqualTo(scenarioId);
        assertThat((List<Number>) allianceBody.get("memberSideIds")).hasSize(2);
        Long allianceSideId = id((Map) allianceBody.get("side"));
        Long alliancePlayingId = ((Number) allianceBody.get("playingOrbatId")).longValue();
        Map alliancePlaying = (Map) call(admin, HttpMethod.GET, orbats + "/" + alliancePlayingId, null)
                .getBody();
        List<Map> allianceNodes = (List<Map>) ((Map) alliancePlaying.get("orbatJson")).get("nodes");
        // alliance root + bravo root + charlie root
        assertThat(allianceNodes).hasSize(3);
        String allianceRootId = (String) allianceNodes.stream()
                .filter(node -> node.get("parentId") == null)
                .findFirst()
                .orElseThrow()
                .get("id");
        assertThat(allianceNodes.stream().filter(node -> allianceRootId.equals(node.get("parentId"))).count()).isEqualTo(2);
        assertThat(allianceNodes.stream().map(n -> ((Number) n.get("homeSideId")).longValue()).toList())
                .contains(bravoId, charlieId);
        assertThat(call(admin, HttpMethod.POST, orbats + "/replica", Map.of("sideId", bravoId)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + id(otherGame) + "/playing-orbats/replica",
                Map.of("sideId", bravoId)).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long secondTheme = id(created(call(admin, HttpMethod.POST, "/api/v1/themes",
                Map.of("name", "Second pact " + suffix, "configJson", Map.of("mode", "dark")))));
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/alliances",
                Map.of("name", "Other pact " + suffix, "colour", "#ccbbaa", "themeId", secondTheme,
                        "memberSideIds", List.of(bravoId, charlieId))).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Map bravoOrbat = (Map) call(admin, HttpMethod.GET, "/api/v1/sides/" + bravoId + "/standard-orbat", null).getBody();
        String bravoRoot = (String) ((List<Map>) ((Map) bravoOrbat.get("orbatJson")).get("nodes")).get(0).get("id");
        assertThat(call(admin, HttpMethod.POST, "/api/v1/users/mark-from-node",
                Map.of("standardOrbatId", id(bravoOrbat), "standardNodeId", bravoRoot, "name", "ally" + suffix,
                        "password", "secret1", "roleIds", List.of(commanderRole))).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        Long allianceVersion = ((Number) alliancePlaying.get("version")).longValue();
        assertThat(call(admin, HttpMethod.PUT, orbats + "/" + alliancePlayingId,
                Map.of("metadata", Map.of("status", "finalized"), "version", allianceVersion)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(users.findByName("ally" + suffix).orElseThrow().getPlayingOrbatId()).isNull();
        assertThat(call(admin, HttpMethod.POST, "/api/v1/games/" + gameId + "/activate", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(users.findByName("ally" + suffix).orElseThrow().getPlayingOrbatId()).isEqualTo(alliancePlayingId);
        Map allyPicture = (Map) call(token("ally" + suffix, "secret1"), HttpMethod.GET, "/api/v1/situation", null).getBody();
        assertThat(idsOf(allyPicture)).containsExactly(alliancePlayingId);
        Map allyOrbat = (Map) ((List) allyPicture.get("orbats")).get(0);
        assertThat(allyOrbat.get("alliance")).isEqualTo(true);
        assertThat(((List<Map>) allyOrbat.get("nodes")).stream().map(n -> ((Number) n.get("homeSideId")).longValue()).toList())
                .contains(bravoId, charlieId);
        assertSituation(token("cmd" + suffix, "secret1"), gameId, playingId);
        assertThat(idsOf((Map) call(admin, HttpMethod.GET, "/api/v1/situation", null).getBody()))
                .contains(playingId, alliancePlayingId);

        assertThat(((List) call(admin, HttpMethod.GET, "/api/v1/games/" + gameId + "/alliances", null).getBody()))
                .hasSize(1);
        assertThat(call(admin, HttpMethod.DELETE, orbats + "/" + alliancePlayingId, null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(((List) call(admin, HttpMethod.GET, "/api/v1/games/" + gameId + "/alliances", null).getBody()))
                .isEmpty();
        assertThat(call(admin, HttpMethod.GET, "/api/v1/sides/" + allianceSideId, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(admin, HttpMethod.POST, orbats + "/replica", Map.of("sideId", charlieId)).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        // sides carry neither game nor scenario
        Map alphaAgain = (Map) call(admin, HttpMethod.GET, "/api/v1/sides/" + alphaId, null).getBody();
        assertThat(alphaAgain.get("gameId")).isNull();
        assertThat(alphaAgain.get("scenarioId")).isNull();

        // audit trail records the mutations
        Map auditPage = (Map) call(admin, HttpMethod.GET, "/api/v1/audit/logs?entityType=Scenario&size=100", null)
                .getBody();
        assertThat(((List<Map>) auditPage.get("items")).stream().map(i -> i.get("action")).toList())
                .contains("CREATE", "ACTIVATE");
        Map sessionPage = (Map) call(admin, HttpMethod.GET, "/api/v1/audit/sessions", null).getBody();
        assertThat((List<Map>) sessionPage.get("items")).isNotEmpty();
        assertThat(sessionPage.toString()).doesNotContain("sessionTokenId");
    }

    @Test
    void functionalitiesAreEnforced() {
        String viewer = viewerToken("viewer1", RoleCodes.COSC);
        assertThat(call(viewer, HttpMethod.GET, "/api/v1/functionalities", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.GET, "/api/v1/roles", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.POST, "/api/v1/themes", Map.of("name", "Nope")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.POST, "/api/v1/node-types", Map.of("code", "X", "name", "X")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.POST, "/api/v1/sides", Map.of("name", "Nope")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.GET, "/api/v1/users", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.GET, "/api/v1/audit/logs", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.POST, "/api/v1/scenarios", Map.of("name", "Nope")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(viewer, HttpMethod.PUT, "/api/v1/sides/1/standard-orbat",
                Map.of("orbatJson", Map.of("nodes", List.of()), "version", 0)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        // themes may be read by anyone signed in, and functionalities are read-only for everyone
        assertThat(call(viewer, HttpMethod.GET, "/api/v1/themes", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        String admin = token("APEX", "123");
        assertThat(call(admin, HttpMethod.GET, "/api/v1/functionalities", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(admin, HttpMethod.POST, "/api/v1/functionalities", Map.of("code", "X")).getStatusCode().value())
                .isIn(404, 405);
        assertThat(call(null, HttpMethod.GET, "/api/v1/functionalities", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void sideApexIsScopedAndCannotEscalate() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        ensureRootNodeTypes(admin);
        Long own = id(created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Own " + suffix))));
        Long foreign = id(created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Foreign " + suffix))));

        var sideApexRole = roles.findByCode(RoleCodes.SIDE_ADMINISTRATOR).orElseThrow();
        assertThat(sideApexRole.getName()).isEqualTo("Side Apex");

        AppUser sideAdmin = new AppUser();
        sideAdmin.setName("tadmin" + suffix);
        sideAdmin.setPasswordHash(passwordEncoder.encode("pw1234"));
        sideAdmin.setRoleIds(List.of(sideApexRole.getId()));
        sideAdmin.setAdministeredSideId(own);
        users.save(sideAdmin);
        ResponseEntity<Map> sideApexLogin = login("tadmin" + suffix, "pw1234");
        assertThat(sideApexLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map) sideApexLogin.getBody().get("me")).get("canWork")).isEqualTo(true);
        String token = token("tadmin" + suffix, "pw1234");

        List<Map> listed = (List<Map>) call(token, HttpMethod.GET, "/api/v1/sides", null).getBody();
        assertThat(listed).extracting(row -> ((Number) row.get("id")).longValue()).containsExactly(own);
        assertThat(call(token, HttpMethod.GET, "/api/v1/sides/" + own, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(token, HttpMethod.GET, "/api/v1/sides/" + foreign, null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(call(token, HttpMethod.PUT, "/api/v1/sides/" + own, Map.of("name", "Own renamed " + suffix))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(token, HttpMethod.PUT, "/api/v1/sides/" + foreign, Map.of("name", "Hijack " + suffix))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.POST, "/api/v1/sides", Map.of("name", "New " + suffix)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.POST, "/api/v1/sides/" + foreign + "/standard-orbat", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.POST, "/api/v1/sides/" + own + "/standard-orbat", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        List<Map> visible = (List<Map>) call(token, HttpMethod.GET, "/api/v1/users", null).getBody();
        assertThat(visible).extracting(u -> u.get("name")).containsExactly("tadmin" + suffix);

        Long adminRole = roles.findByCode(RoleCodes.ADMINISTRATOR).orElseThrow().getId();
        assertThat(call(token, HttpMethod.PATCH, "/api/v1/users/" + sideAdmin.getId(),
                Map.of("roleIds", List.of(adminRole))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.PATCH, "/api/v1/users/" + sideAdmin.getId(),
                Map.of("roleIds", List.of(sideApexRole.getId()))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.PATCH, "/api/v1/users/" + users.findByName("APEX").orElseThrow().getId(),
                Map.of("active", false)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        Map scenario = created(call(admin, HttpMethod.POST, "/api/v1/scenarios", Map.of("name", "Scn " + suffix)));
        Long scenarioId = id(scenario);
        Map game = created(call(admin, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/games",
                Map.of("name", "Game " + suffix)));
        Long gameId = id(game);

        assertThat(call(token, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/directives",
                Map.of("sideId", own, "dateTime", "2026-01-15T10:00:00", "directive", "<p>Own</p>"))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.POST, "/api/v1/scenarios/" + scenarioId + "/directives",
                Map.of("sideId", foreign, "dateTime", "2026-01-15T11:00:00", "directive", "<p>Foreign</p>"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        List<Map> directives = (List<Map>) call(token, HttpMethod.GET,
                "/api/v1/scenarios/" + scenarioId + "/directives", null).getBody();
        assertThat(directives).hasSize(1);
        assertThat(((Number) directives.get(0).get("sideId")).longValue()).isEqualTo(own);

        assertThat(call(token, HttpMethod.POST, "/api/v1/games/" + gameId + "/aims",
                Map.of("sideId", own, "nationalAim", "<p>N</p>", "militaryAim", "<p>M</p>"))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.POST, "/api/v1/games/" + gameId + "/aims",
                Map.of("sideId", foreign, "nationalAim", "<p>N</p>", "militaryAim", "<p>M</p>"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/lrv-base",
                Map.of("label", "Base " + suffix, "active", true, "sideId", own, "latitude", 12.5, "longitude", 77.1))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/lrv-base",
                Map.of("label", "Foreign Base " + suffix, "active", true, "sideId", foreign, "latitude", 1.0,
                        "longitude", 1.0))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(token, HttpMethod.POST, "/api/v1/enums/day-night",
                Map.of("label", "Twilight " + suffix, "active", true)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void chooseThemeAndPatchUser() {
        String admin = token("APEX", "123");
        Long themeId = id(created(call(admin, HttpMethod.POST, "/api/v1/themes",
                Map.of("name", "Night " + UUID.randomUUID(), "configJson", Map.of("mode", "dark")))));
        ResponseEntity<Object> chosen = call(admin, HttpMethod.PATCH, "/api/v1/users/me/theme", Map.of("themeId", themeId));
        assertThat(chosen.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) ((Map) chosen.getBody()).get("themeId")).longValue()).isEqualTo(themeId);
        assertThat(call(admin, HttpMethod.PATCH, "/api/v1/users/me/theme", Map.of("themeId", 987654)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(admin, HttpMethod.DELETE, "/api/v1/themes/" + themeId, null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Long apexId = users.findByName("APEX").orElseThrow().getId();
        assertThat(call(admin, HttpMethod.PATCH, "/api/v1/users/" + apexId, Map.of("active", false)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(admin, HttpMethod.GET, "/api/v1/users/" + apexId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(admin, HttpMethod.GET, "/api/v1/users/abc", null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(admin, HttpMethod.GET, "/api/v1/users/999999", null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void nodeTypePropertiesRoundTripAndOrbatRules() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        ensureRootNodeTypes(admin);
        String parentCode = "WING" + suffix;
        String renamedCode = "WING2" + suffix;
        String childCode = "FLIGHT" + suffix;

        Map<String, Object> parent = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody(parentCode, "Wing", null)));
        @SuppressWarnings("unchecked")
        Map<String, Object> parentProperties = (Map<String, Object>) parent.get("properties");
        assertThat(parentProperties).doesNotContainKey("seeded");
        assertThat(parentProperties.get("root")).isEqualTo(false);
        assertThat(parentProperties).doesNotContainKey("parents");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("root", false);
        properties.put("parents", List.of(parentCode.toLowerCase()));
        properties.put("level", deepLevelId);
        properties.put("fields", List.of(
                choiceField("role", "Role", true, List.of("Air Defence", "assault")),
                choiceField("strength", "Strength", false, null)));
        ((Map<String, Object>) ((List<?>) properties.get("fields")).get(1)).put("type", "number");
        ((Map<String, Object>) ((List<?>) properties.get("fields")).get(1)).remove("options");
        Map<String, Object> child = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody(childCode, "Flight", properties)));
        @SuppressWarnings("unchecked")
        Map<String, Object> stored = (Map<String, Object>) child.get("properties");
        assertThat(stored.get("parents")).isEqualTo(List.of(parentCode));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> storedFields = (List<Map<String, Object>>) stored.get("fields");
        assertThat(storedFields.get(0).get("options")).isEqualTo(List.of("air_defence", "assault"));
        assertThat(storedFields.get(1)).doesNotContainKey("options");

        ResponseEntity<Object> seededAttempt = call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("BAD" + suffix, "Bad", Map.of("seeded", true)));
        assertThat(seededAttempt.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fieldErrors(seededAttempt)).containsEntry("properties.seeded", "This property is not supported.");
        assertThat(call(admin, HttpMethod.POST, "/api/v1/node-types", nodeTypeBody(childCode, "Again", null)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        // Codes are stable system keys: a PUT with a different code keeps the original.
        Map<String, Object> renamedBody = nodeTypeBody(renamedCode, "Wing Renamed", NodeTypeRulesEmpty());
        ResponseEntity<Object> renamedResponse = call(admin, HttpMethod.PUT, "/api/v1/node-types/" + id(parent), renamedBody);
        assertThat(renamedResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, Object> renamed = (Map<String, Object>) renamedResponse.getBody();
        assertThat(renamed.get("code")).isEqualTo(parentCode);
        assertThat(renamed.get("name")).isEqualTo("Wing Renamed");
        @SuppressWarnings("unchecked")
        Map<String, Object> childAgain = (Map<String, Object>) call(admin, HttpMethod.GET, "/api/v1/node-types/" + id(child), null)
                .getBody();
        assertThat(((Map<?, ?>) childAgain.get("properties")).get("parents")).isEqualTo(List.of(parentCode));

        Map<String, Object> disposable = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("HOLD" + suffix, "Holder", Map.of("root", false, "parents", List.of(parentCode), "fields", List.of()))));
        ResponseEntity<Object> removedParentLink = call(admin, HttpMethod.DELETE, "/api/v1/node-types/" + id(disposable), null);
        assertThat(removedParentLink.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ensureRootNodeTypes(admin);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> catalogue = (List<Map<String, Object>>) call(admin, HttpMethod.GET, "/api/v1/node-types", null)
                .getBody();
        Map<String, Object> sideType = catalogue.stream().filter(type -> "SIDE".equals(type.get("code"))).findFirst().orElseThrow();
        Map<String, Object> renameSide = nodeTypeBody("SIDE_RENAMED", "Side",
                Map.of("root", true, "parents", List.of("ALLIANCE"), "fields", List.of(), "level", sideLevelId));
        assertThat(call(admin, HttpMethod.PUT, "/api/v1/node-types/" + id(sideType), renameSide).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(admin, HttpMethod.DELETE, "/api/v1/node-types/" + id(sideType), null).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        Map<String, Object> side = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Props " + suffix)));
        Long sideId = id(side);
        @SuppressWarnings("unchecked")
        Map<String, Object> orbat = (Map<String, Object>) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null)
                .getBody();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = new ArrayList<>((List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        String rootId = (String) nodes.get(0).get("id");
        long version = ((Number) orbat.get("version")).longValue();
        String wingId = UUID.randomUUID().toString();
        String flightId = UUID.randomUUID().toString();
        nodes.add(node(wingId, rootId, id(parent), sideId, "1 Wing"));
        Map<String, Object> flight = node(flightId, wingId, id(child), sideId, "1 Flight");
        nodes.add(flight);

        ResponseEntity<Object> missing = saveOrbat(admin, sideId, nodes, version);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) missing.getBody()).get("message"))).contains("Role");

        flight.put("role", "nope");
        assertThat(saveOrbat(admin, sideId, nodes, version).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        flight.put("role", "assault");
        flight.put("strength", "lots");
        ResponseEntity<Object> badNumber = saveOrbat(admin, sideId, nodes, version);
        assertThat(badNumber.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) badNumber.getBody()).get("message"))).contains("Strength");
        flight.remove("strength");
        flight.put("parentId", rootId);
        ResponseEntity<Object> badParent = saveOrbat(admin, sideId, nodes, version);
        assertThat(badParent.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) badParent.getBody()).get("message"))).contains("can sit only at depth");
        flight.put("parentId", wingId);

        Map<String, Object> rootOnly = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("TOP" + suffix, "Top",
                        Map.of("root", true, "fields", List.of(), "level", allianceLevelId))));
        nodes.add(node(UUID.randomUUID().toString(), rootId, id(rootOnly), sideId, "Nested top"));
        ResponseEntity<Object> nestedRoot = saveOrbat(admin, sideId, nodes, version);
        assertThat(nestedRoot.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) nestedRoot.getBody()).get("message"))).contains("can sit only at depth");
        nodes.remove(nodes.size() - 1);

        ResponseEntity<Object> saved = saveOrbat(admin, sideId, nodes, version);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void nodeTypeCsvImportUpdatesAndLeavesOtherTypes() {
        String admin = token("APEX", "123");
        ensureRootNodeTypes(admin);
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String code = "CSV" + suffix;
        created(call(admin, HttpMethod.POST, "/api/v1/node-types", nodeTypeBody("KEEP" + suffix, "Keep", null)));

        String csv = "code,name,description,icon_path,root,parents,sides,services,level,fields_json\n"
                + code + ",Imported,,circle.svg,false,,,,Open,[]\n";
        ResponseEntity<Object> imported = importCsv(admin, csv);
        assertThat(imported.getStatusCode()).as(String.valueOf(imported.getBody())).isEqualTo(HttpStatus.OK);
        assertThat(((Map<?, ?>) imported.getBody()).get("created")).isEqualTo(1);

        String again = "code,name,description,icon_path,root,parents,sides,services,level,fields_json\n"
                + code + ",Renamed,,circle.svg,false,,,,Open,[]\n";
        ResponseEntity<Object> updated = importCsv(admin, again);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map<?, ?>) updated.getBody()).get("updated")).isEqualTo(1);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> catalogue = (List<Map<String, Object>>) call(admin, HttpMethod.GET, "/api/v1/node-types", null)
                .getBody();
        assertThat(catalogue.stream().filter(type -> code.equals(type.get("code"))).findFirst().orElseThrow().get("name"))
                .isEqualTo("Renamed");
        assertThat(catalogue.stream().anyMatch(type -> ("KEEP" + suffix).equals(type.get("code")))).isTrue();

        ResponseEntity<Object> bad = importCsv(admin, "nope\n");
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<String> exported = exportCsv(admin);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exported.getBody()).contains(code);

        String extra = "GONE" + suffix;
        created(call(admin, HttpMethod.POST, "/api/v1/node-types", nodeTypeBody(extra, "Gone", null)));
        String replaceCsv = "code,name,description,icon_path,root,parents,sides,services,level,fields_json\n"
                + code + ",Kept,,circle.svg,false,,,,Open,[]\n";
        ResponseEntity<Object> replaced = importCsv(admin, replaceCsv, true);
        assertThat(replaced.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) ((Map<?, ?>) replaced.getBody()).get("deleted")).intValue()).isGreaterThanOrEqualTo(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> afterReplace = (List<Map<String, Object>>) call(admin, HttpMethod.GET,
                "/api/v1/node-types", null).getBody();
        assertThat(afterReplace.stream().anyMatch(type -> extra.equals(type.get("code")))).isFalse();
        assertThat(afterReplace.stream().anyMatch(type -> ("KEEP" + suffix).equals(type.get("code")))).isFalse();
    }

    @Test
    void deletingANodeTypeRemovesMatchingOrbatNodesAndUnmarksUsers() {
        String admin = token("APEX", "123");
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        ensureRootNodeTypes(admin);
        Map<String, Object> type = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("DROP" + suffix, "Drop me",
                        Map.of("root", false, "parents", List.of("SIDE"), "fields", List.of()))));
        Map<String, Object> side = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Strip " + suffix)));
        Long sideId = id(side);
        @SuppressWarnings("unchecked")
        Map<String, Object> orbat = (Map<String, Object>) call(admin, HttpMethod.GET,
                "/api/v1/sides/" + sideId + "/standard-orbat", null).getBody();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = new ArrayList<>(
                (List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        String rootId = (String) nodes.get(0).get("id");
        String childId = UUID.randomUUID().toString();
        nodes.add(node(childId, rootId, id(type), sideId, "To drop"));
        assertThat(saveOrbat(admin, sideId, nodes, ((Number) orbat.get("version")).longValue()).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        Long commanderRole = roles.findByCode(RoleCodes.COSC).orElseThrow().getId();
        String userName = "mark" + suffix.toLowerCase();
        ResponseEntity<Object> marked = call(admin, HttpMethod.POST, "/api/v1/users/mark-from-node",
                Map.of("standardOrbatId", ((Number) orbat.get("id")).longValue(), "standardNodeId", childId, "name",
                        userName, "password", "secret1", "roleIds", List.of(commanderRole)));
        assertThat(marked.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Object> deleted = call(admin, HttpMethod.DELETE, "/api/v1/node-types/" + id(type), null);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        @SuppressWarnings("unchecked")
        Map<String, Object> leftover = (Map<String, Object>) call(admin, HttpMethod.GET,
                "/api/v1/sides/" + sideId + "/standard-orbat", null).getBody();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> leftoverNodes = (List<Map<String, Object>>) ((Map<?, ?>) leftover.get("orbatJson"))
                .get("nodes");
        assertThat(leftoverNodes.stream().noneMatch(node -> childId.equals(node.get("id")))).isTrue();
        assertThat(leftoverNodes.stream().anyMatch(node -> rootId.equals(node.get("id")))).isTrue();
        AppUser unmarked = users.findByName(userName).orElseThrow();
        assertThat(unmarked.getStandardNodeId()).isNull();
        assertThat(unmarked.getStandardOrbatId()).isNull();
    }

    @Test
    void unitLevelsAndPlacementRulesCoverCatalogueAndTrees() {
        String admin = token("APEX", "123");
        ensureRootNodeTypes(admin);
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        ResponseEntity<Object> missingLevel = call(admin, HttpMethod.POST, "/api/v1/node-types",
                Map.of("code", "NOLEVEL" + suffix, "name", "No level", "iconPath", "circle.svg",
                        "properties", Map.of("root", false, "fields", List.of())));
        assertThat(missingLevel.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fieldErrors(missingLevel)).containsEntry("properties.level", "Choose a Level.");

        ResponseEntity<Object> badBand = call(admin, HttpMethod.POST, "/api/v1/unit-level-types",
                Map.of("name", "Inverted " + suffix, "sides", List.of(), "services", List.of(),
                        "minLevel", 5, "maxLevel", 8));
        assertThat(badBand.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fieldErrors(badBand)).containsEntry("maxLevel", "Maximum level must be at most the minimum level.");

        ResponseEntity<Object> negative = call(admin, HttpMethod.POST, "/api/v1/unit-level-types",
                Map.of("name", "Neg " + suffix, "sides", List.of(), "services", List.of(), "minLevel", -1));
        assertThat(negative.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        Long open = ensureLevel(admin, "Span " + suffix, 88, null);
        Long shallow = ensureLevel(admin, "Shallow " + suffix, 10, 5);
        Long tight = ensureLevel(admin, "Tight " + suffix, 2, 1);
        Map<String, Object> span = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("SPAN" + suffix, "Span", Map.of("root", false, "fields", List.of(), "level", open))));
        Map<String, Object> high = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("HIGH" + suffix, "High", Map.of("root", false, "fields", List.of(), "level", shallow))));
        Map<String, Object> tightType = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("TIGHT" + suffix, "Tight", Map.of("root", false, "fields", List.of(), "level", tight))));

        Map<String, Object> side = created(call(admin, HttpMethod.POST, "/api/v1/sides", force(admin, "Depth " + suffix)));
        Long sideId = id(side);
        Map<String, Object> orbat = (Map<String, Object>) call(admin, HttpMethod.GET,
                "/api/v1/sides/" + sideId + "/standard-orbat", null).getBody();
        List<Map<String, Object>> nodes = new ArrayList<>(
                (List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        String rootId = (String) nodes.get(0).get("id");
        long version = ((Number) orbat.get("version")).longValue();
        String spanId = UUID.randomUUID().toString();
        nodes.add(node(spanId, rootId, id(span), sideId, "Span"));
        assertThat(saveOrbat(admin, sideId, nodes, version).getStatusCode()).isEqualTo(HttpStatus.OK);

        orbat = (Map<String, Object>) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null)
                .getBody();
        version = ((Number) orbat.get("version")).longValue();
        nodes = new ArrayList<>((List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        nodes.add(node(UUID.randomUUID().toString(), rootId, id(high), sideId, "Too shallow"));
        ResponseEntity<Object> tooShallow = saveOrbat(admin, sideId, nodes, version);
        assertThat(tooShallow.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) tooShallow.getBody()).get("message"))).contains("can sit only at depth");

        String leafId = UUID.randomUUID().toString();
        nodes = new ArrayList<>((List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        nodes.add(node(leafId, spanId, id(tightType), sideId, "Leaf"));
        assertThat(saveOrbat(admin, sideId, nodes, version).getStatusCode()).isEqualTo(HttpStatus.OK);

        orbat = (Map<String, Object>) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null)
                .getBody();
        version = ((Number) orbat.get("version")).longValue();
        nodes = new ArrayList<>((List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        String otherId = UUID.randomUUID().toString();
        nodes.add(node(otherId, rootId, id(span), sideId, "Other"));
        for (Map<String, Object> row : nodes) {
            if (spanId.equals(row.get("id"))) {
                row.put("parentId", otherId);
            }
        }
        ResponseEntity<Object> subtree = saveOrbat(admin, sideId, nodes, version);
        assertThat(subtree.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(((Map<?, ?>) subtree.getBody()).get("message"))).contains("Tight");

        ResponseEntity<Object> levelChange = call(admin, HttpMethod.PUT, "/api/v1/node-types/" + id(span),
                nodeTypeBody("SPAN" + suffix, "Span", Map.of("root", false, "fields", List.of(), "level", shallow)));
        assertThat(levelChange.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(String.valueOf(((Map<?, ?>) levelChange.getBody()).get("message"))).contains("Span");

        Long airId = forceServiceId(admin, "Air");
        Long landId = forceServiceId(admin, "Land");
        Map<String, Object> airType = created(call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("AIRU" + suffix, "Air unit",
                        Map.of("root", false, "fields", List.of(), "level", open, "services", List.of(airId)))));
        orbat = (Map<String, Object>) call(admin, HttpMethod.GET, "/api/v1/sides/" + sideId + "/standard-orbat", null)
                .getBody();
        version = ((Number) orbat.get("version")).longValue();
        nodes = new ArrayList<>((List<Map<String, Object>>) ((Map<?, ?>) orbat.get("orbatJson")).get("nodes"));
        nodes.add(node(UUID.randomUUID().toString(), rootId, id(airType), sideId, "Air node"));
        ResponseEntity<Object> airSaved = saveOrbat(admin, sideId, nodes, version);
        assertThat(airSaved.getStatusCode()).as(String.valueOf(airSaved.getBody())).isEqualTo(HttpStatus.OK);
        ResponseEntity<Object> sideService = call(admin, HttpMethod.PUT, "/api/v1/node-types/" + catalogueId(admin, "SIDE"),
                nodeTypeBody("SIDE", "Side", Map.of("root", true, "parents", List.of("ALLIANCE"), "fields", List.of(),
                        "level", sideLevelId, "services", List.of(landId))));
        assertThat(sideService.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(String.valueOf(((Map<?, ?>) sideService.getBody()).get("message"))).contains("Force service");

        NodeType spanRow = nodeTypeRows.findById(id(span)).orElseThrow();
        Map<String, Object> spanProperties = new LinkedHashMap<>(spanRow.getProperties());
        spanProperties.remove("level");
        spanRow.setProperties(spanProperties);
        nodeTypeRows.save(spanRow);
        ResponseEntity<Object> sideSaved = call(admin, HttpMethod.PUT, "/api/v1/node-types/" + catalogueId(admin, "SIDE"),
                nodeTypeBody("SIDE", "Side", Map.of("root", true, "parents", List.of("ALLIANCE"), "fields", List.of(),
                        "level", openLevelId)));
        assertThat(sideSaved.getStatusCode()).as(String.valueOf(sideSaved.getBody())).isEqualTo(HttpStatus.OK);
    }

    private Long catalogueId(String admin, String code) {
        List<Map<String, Object>> catalogue = (List<Map<String, Object>>) call(admin, HttpMethod.GET, "/api/v1/node-types",
                null).getBody();
        return id(catalogue.stream().filter(type -> code.equals(type.get("code"))).findFirst().orElseThrow());
    }

    private Long forceServiceId(String admin, String label) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) call(admin, HttpMethod.GET,
                "/api/v1/enums/force-service/choices", null).getBody();
        return id(rows.stream().filter(row -> label.equalsIgnoreCase(String.valueOf(row.get("label")))).findFirst()
                .orElseThrow());
    }

    // ---- helpers

    private String viewerToken(String name, String roleCode) {
        if (users.findByName(name).isEmpty()) {
            AppUser user = new AppUser();
            user.setName(name);
            user.setPasswordHash(passwordEncoder.encode("pw1234"));
            user.setRoleIds(List.of(roles.findByCode(roleCode).orElseThrow().getId()));
            users.save(user);
        }
        return token(name, "pw1234");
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

    private ResponseEntity<Object> saveOrbat(String token, Long sideId, List<Map<String, Object>> nodes, long version) {
        return call(token, HttpMethod.PUT, "/api/v1/sides/" + sideId + "/standard-orbat",
                Map.of("orbatJson", Map.of("nodes", nodes), "version", version));
    }

    private Map<String, Object> nodeTypeBody(String code, String name, Map<String, Object> properties) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", name);
        body.put("iconPath", "circle.svg");
        Map<String, Object> stored = properties == null ? new LinkedHashMap<>() : new LinkedHashMap<>(properties);
        stored.putIfAbsent("root", false);
        stored.putIfAbsent("fields", List.of());
        if (!stored.containsKey("level") && openLevelId != null) {
            stored.put("level", openLevelId);
        }
        body.put("properties", stored);
        return body;
    }

    private static Map<String, Object> choiceField(String key, String label, boolean required, List<String> options) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("key", key);
        field.put("label", label);
        field.put("type", "choice");
        field.put("required", required);
        if (options != null) {
            field.put("options", options);
        }
        return field;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> fieldErrors(ResponseEntity<Object> response) {
        return (Map<String, String>) ((Map<?, ?>) response.getBody()).get("fieldErrors");
    }

    private Map<String, Object> NodeTypeRulesEmpty() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("root", false);
        properties.put("fields", List.of());
        properties.put("level", openLevelId);
        return properties;
    }

    private static Map<String, Object> node(String id, String parentId, Long nodeTypeId, Long homeSideId, String name) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("parentId", parentId);
        node.put("nodeTypeId", nodeTypeId);
        node.put("homeSideId", homeSideId);
        node.put("name", name);
        return node;
    }

    private void assertSituation(String bearer, Long gameId, Long playingOrbatId) {
        Map picture = (Map) call(bearer, HttpMethod.GET, "/api/v1/situation", null).getBody();
        assertThat(((Number) picture.get("gameId")).longValue()).isEqualTo(gameId);
        assertThat(idsOf(picture)).containsExactly(playingOrbatId);
        Map shown = (Map) ((List) picture.get("orbats")).get(0);
        assertThat((List) shown.get("nodes")).isNotEmpty();
    }

    private static List<Long> idsOf(Map picture) {
        return ((List<Map>) picture.get("orbats")).stream()
                .map(item -> ((Number) item.get("playingOrbatId")).longValue())
                .toList();
    }

    private static Long id(Map body) {
        return ((Number) body.get("id")).longValue();
    }

    private static Map created(ResponseEntity<Object> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return (Map) response.getBody();
    }

    private ResponseEntity<Map> login(String name, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.postForEntity("/api/v1/auth/login",
                new HttpEntity<>(Map.of("name", name, "password", password), headers), Map.class);
    }

    private String token(String name, String password) {
        ResponseEntity<Map> response = login(name, password);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("token");
    }

    private void ensureRootNodeTypes(String admin) {
        ensureForceServices(admin);
        openLevelId = ensureLevel(admin, "Open", 88, null);
        sideLevelId = ensureLevel(admin, "Side", 1, 1);
        allianceLevelId = ensureLevel(admin, "Alliance", 0, 0);
        deepLevelId = ensureLevel(admin, "Deep", 10, 2);
        Map<String, Object> alliance = new LinkedHashMap<>();
        alliance.put("root", true);
        alliance.put("fields", List.of());
        alliance.put("level", allianceLevelId);
        ResponseEntity<Object> allianceCreated = call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("ALLIANCE", "Alliance", alliance));
        if (allianceCreated.getStatusCode() != HttpStatus.CREATED && allianceCreated.getStatusCode() != HttpStatus.CONFLICT) {
            assertThat(allianceCreated.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        }
        Map<String, Object> side = new LinkedHashMap<>();
        side.put("root", true);
        side.put("parents", List.of("ALLIANCE"));
        side.put("fields", List.of());
        side.put("level", sideLevelId);
        ResponseEntity<Object> sideCreated = call(admin, HttpMethod.POST, "/api/v1/node-types",
                nodeTypeBody("SIDE", "Side", side));
        if (sideCreated.getStatusCode() != HttpStatus.CREATED && sideCreated.getStatusCode() != HttpStatus.CONFLICT) {
            assertThat(sideCreated.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        }
    }

    private void ensureForceServices(String admin) {
        for (String label : List.of("Air", "Land", "Naval")) {
            ResponseEntity<Object> created = call(admin, HttpMethod.POST, "/api/v1/enums/force-service",
                    Map.of("label", label, "active", true));
            if (created.getStatusCode() != HttpStatus.CREATED && created.getStatusCode() != HttpStatus.CONFLICT
                    && created.getStatusCode() != HttpStatus.BAD_REQUEST) {
                assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Long ensureLevel(String admin, String name, int min, Integer max) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) call(admin, HttpMethod.GET, "/api/v1/unit-level-types", null)
                .getBody();
        for (Map<String, Object> row : rows) {
            if (name.equalsIgnoreCase(String.valueOf(row.get("name")))) {
                return ((Number) row.get("id")).longValue();
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("sides", List.of());
        body.put("services", List.of());
        body.put("minLevel", min);
        body.put("maxLevel", max);
        Map<String, Object> created = created(call(admin, HttpMethod.POST, "/api/v1/unit-level-types", body));
        return id(created);
    }

    private ResponseEntity<Object> importCsv(String token, String csv) {
        return importCsv(token, csv, false);
    }

    private ResponseEntity<Object> importCsv(String token, String csv, boolean replace) {
        LinkedMultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "node-types.csv";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        String path = replace ? "/api/v1/node-types/import?replace=true" : "/api/v1/node-types/import";
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Object.class);
    }

    private ResponseEntity<String> exportCsv(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setAccept(List.of(MediaType.parseMediaType("text/csv")));
        return rest.exchange("/api/v1/node-types/export", HttpMethod.GET, new HttpEntity<>(headers), String.class);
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
