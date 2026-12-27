package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AllianceMember;
import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Game;
import com.gis.warplan.domain.PlayingOrbat;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.AllianceMemberRepository;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.GameRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.security.UserPrincipal;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

/** Playing ORBATs of a game: replicas of standard ORBATs, alliance ORBATs, editing and finalizing. */
@Service
public class PlayingOrbatService {

    private static final Logger log = LogManager.getLogger(PlayingOrbatService.class);

    private final PlayingOrbatRepository playingOrbats;
    private final GameRepository games;
    private final SideRepository sides;
    private final AllianceMemberRepository allianceMembers;
    private final AppUserRepository users;
    private final SideService sideService;
    private final OrbatSupport support;
    private final AccessService access;
    private final AuditService audit;
    private final ActivationService activation;
    private final DomainEventPublisher realtime;
    private final RootCatalogueService rootCatalogue;
    private final StandardOrbatService standardOrbatService;
    private final LandResourceValidator landResources;
    private final com.gis.warplan.repository.StandardOrbatRepository standardOrbats;

    public PlayingOrbatService(PlayingOrbatRepository playingOrbats,
            GameRepository games, SideRepository sides, AllianceMemberRepository allianceMembers,
            AppUserRepository users, SideService sideService, OrbatSupport support, AccessService access,
            AuditService audit, ActivationService activation, DomainEventPublisher realtime,
            RootCatalogueService rootCatalogue, StandardOrbatService standardOrbatService,
            LandResourceValidator landResources, com.gis.warplan.repository.StandardOrbatRepository standardOrbats) {
        this.landResources = landResources;
        this.standardOrbats = standardOrbats;
        this.playingOrbats = playingOrbats;
        this.games = games;
        this.sides = sides;
        this.allianceMembers = allianceMembers;
        this.users = users;
        this.sideService = sideService;
        this.support = support;
        this.access = access;
        this.audit = audit;
        this.activation = activation;
        this.realtime = realtime;
        this.rootCatalogue = rootCatalogue;
        this.standardOrbatService = standardOrbatService;
    }

    @Transactional(readOnly = true)
    public List<PlayingOrbat> list(Long gameId) {
        access.requireAnyFunctionality(
                FunctionalityCodes.MANAGE_PLAYING_ORBAT,
                FunctionalityCodes.MANAGE_ALLIANCE,
                FunctionalityCodes.VIEW_ORBAT);
        requireGame(gameId);
        List<PlayingOrbat> rows = playingOrbats.findByGameIdOrderByNameAsc(gameId);
        if (access.isAdministrator()) {
            return rows;
        }
        Long own = access.orbatSideId();
        if (own == null) {
            return List.of();
        }
        return rows.stream().filter(row -> own.equals(row.getSideId())).toList();
    }

    /** Readable by ORBAT managers, viewers of their own side, and assigned marked users. */
    @Transactional(readOnly = true)
    public PlayingOrbat get(Long gameId, Long id) {
        UserPrincipal principal = access.requirePrincipal();
        requireGame(gameId);
        PlayingOrbat orbat = find(gameId, id);
        boolean manager = access.isAdministrator() || principal.hasFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT)
                || principal.hasFunctionality(FunctionalityCodes.MANAGE_ALLIANCE);
        if (manager) {
            if (!access.isAdministrator()) {
                access.requireOrbatSideAccess(orbat.getSideId());
            }
            return orbat;
        }
        if (principal.hasFunctionality(FunctionalityCodes.VIEW_ORBAT)) {
            access.requireOrbatSideAccess(orbat.getSideId());
            return orbat;
        }
        boolean assigned = users.findById(principal.userId())
                .map(user -> id.equals(user.getPlayingOrbatId())).orElse(false);
        if (!assigned) {
            throw new ForbiddenException("You do not have access to this playing ORBAT.");
        }
        return orbat;
    }

    @Transactional
    public PlayingOrbat replicate(Long gameId, Long sideId) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT);
        Game game = requireGame(gameId);
        Side side = sides.findById(sideId).orElseThrow(() -> new NotFoundException("Side not found."));
        access.requireSideScope(sideId);
        if (!SideService.KIND_SIDE.equals(side.getKind())) {
            throw new BadRequestException("Use the alliance endpoint to create an alliance ORBAT.");
        }
        requireAvailable(gameId, side);
        StandardOrbat standard = standardOrbat(side);
        PlayingOrbat orbat = new PlayingOrbat();
        orbat.setName(side.getName());
        orbat.setSideId(sideId);
        orbat.setGameId(game.getId());
        orbat.setScenarioId(game.getScenarioId());
        orbat.setStandardOrbatId(standard.getId());
        orbat.setOrbatJson(OrbatSupport.document(OrbatSupport.replicate(OrbatSupport.nodesOf(standard.getOrbatJson()),
                null)));
        orbat.setMetadata(draftMetadata());
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        PlayingOrbat saved = playingOrbats.saveAndFlush(orbat);
        log.info("playing_orbat.replicated id={} gameId={} sideId={}", saved.getId(), gameId, sideId);
        audit.record("CREATE", "PlayingOrbat", saved.getId(), "Playing ORBAT replicated for " + side.getName(),
                Map.of("gameId", gameId, "scenarioId", String.valueOf(game.getScenarioId()), "sideId", sideId));
        realtime.emit(RealtimeEventTypes.PLAYING_ORBAT_CREATED, "PlayingOrbat", saved.getId(), gameId, sideId,
                saved.getVersion(), "Playing ORBAT " + saved.getName() + " was created.",
                Map.of("name", saved.getName()), Audience.playingOrbat(saved.getId(), gameId, sideId));
        return saved;
    }

    @Transactional
    public PlayingOrbat update(Long gameId, Long id, Map<String, Object> orbatJson, Map<String, Object> metadata,
            Long version) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT, FunctionalityCodes.MANAGE_ALLIANCE);
        Game game = requireGame(gameId);
        PlayingOrbat orbat = find(gameId, id);
        if (!Objects.equals(orbat.getVersion(), version)) {
            throw new ConflictException("The playing ORBAT was changed by someone else. Reload and try again.");
        }
        boolean wasFinalized = finalized(orbat.getMetadata());
        Map<String, Object> merged = new LinkedHashMap<>(orbat.getMetadata() == null ? Map.of() : orbat.getMetadata());
        if (metadata != null) {
            merged.putAll(metadata);
        }
        String status = status(merged);
        if (wasFinalized) {
            if (orbatJson != null || !OrbatSupport.STATUS_DRAFT.equals(status)) {
                throw new ConflictException(
                        "Re-edit this playing ORBAT before changing it. Finalize it again when the edits are done.");
            }
        }
        merged.put("status", status);
        if (orbatJson != null) {
            support.validate(orbatJson);
            List<Map<String, Object>> arsenals = new ArrayList<>();
            for (com.gis.warplan.domain.StandardOrbat standard : standardOrbats.findAll()) {
                arsenals.add(standard.getMetadata());
            }
            landResources.validateNodesAgainstAllArsenals(orbatJson, arsenals);
            orbat.setOrbatJson(orbatJson);
        }
        orbat.setMetadata(merged);
        orbat.setScenarioId(game.getScenarioId());
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        PlayingOrbat saved = playingOrbats.saveAndFlush(orbat);
        log.info("playing_orbat.updated id={} gameId={} status={}", saved.getId(), gameId, status);
        int assigned = 0;
        if (OrbatSupport.STATUS_FINALIZED.equals(status)) {
            support.validate(saved.getOrbatJson());
            assigned = assignUsers(saved);
        }
        activation.reconcile();
        String action = OrbatSupport.STATUS_FINALIZED.equals(status) ? "FINALIZE" : wasFinalized ? "REOPEN" : "UPDATE";
        audit.record(action, "PlayingOrbat",
                saved.getId(), "Playing ORBAT " + saved.getName() + " saved as " + status,
                Map.of("gameId", gameId, "scenarioId", String.valueOf(saved.getScenarioId()), "status", status, "version",
                        saved.getVersion(), "usersAssigned", assigned));
        String type = OrbatSupport.STATUS_FINALIZED.equals(status)
                ? RealtimeEventTypes.PLAYING_ORBAT_FINALIZED
                : wasFinalized ? RealtimeEventTypes.PLAYING_ORBAT_REOPENED : RealtimeEventTypes.PLAYING_ORBAT_UPDATED;
        String message = "Playing ORBAT " + saved.getName() + " was "
                + (OrbatSupport.STATUS_FINALIZED.equals(status) ? "finalized"
                        : wasFinalized ? "reopened" : "updated")
                + ".";
        Audience orbatAudience = Audience.playingOrbat(saved.getId(), gameId, saved.getSideId());
        realtime.emit(type, "PlayingOrbat", saved.getId(), gameId, saved.getSideId(), saved.getVersion(), message,
                Map.of("name", saved.getName(), "status", status), orbatAudience);
        return saved;
    }

    public record ChangeResult(Long id, Long gameId, Long sideId, Long version,
            List<Map<String, Object>> changedNodes, List<String> removedIds) {
    }

    /** Applies only the changed nodes of a playing ORBAT. */
    @Transactional
    public ChangeResult applyChanges(Long gameId, Long id, Long version, List<Map<String, Object>> changes) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT, FunctionalityCodes.MANAGE_ALLIANCE);
        requireGame(gameId);
        PlayingOrbat orbat = playingOrbats.lockByIdAndGameId(id, gameId)
                .orElseThrow(() -> new NotFoundException("Playing ORBAT not found."));
        if (finalized(orbat.getMetadata())) {
            throw new ConflictException(
                    "Re-edit this playing ORBAT before changing it. Finalize it again when the edits are done.");
        }
        if (version == null) {
            throw new BadRequestException("version is required.");
        }
        if (changes == null || changes.isEmpty()) {
            throw new BadRequestException("Provide changes.");
        }
        boolean versionMatches = Objects.equals(orbat.getVersion(), version);
        OrbatChanges.Result applied = OrbatChanges.apply(orbat.getOrbatJson(), changes, versionMatches);
        support.validate(applied.orbatJson());
        List<Map<String, Object>> arsenals = new ArrayList<>();
        for (StandardOrbat standard : standardOrbats.findAll()) {
            arsenals.add(standard.getMetadata());
        }
        landResources.validateNodesAgainstAllArsenals(applied.orbatJson(), arsenals);
        orbat.setOrbatJson(applied.orbatJson());
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        PlayingOrbat saved = playingOrbats.saveAndFlush(orbat);
        audit.record("UPDATE", "PlayingOrbat", saved.getId(), "Playing ORBAT " + saved.getName() + " changes saved",
                Map.of("gameId", gameId, "changedNodes", applied.changedNodes().size(), "version", saved.getVersion()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", saved.getName());
        details.put("status", status(saved.getMetadata()));
        details.put("partial", true);
        details.put("changedNodes", applied.changedNodes());
        details.put("removedIds", applied.removedIds());
        realtime.emit(RealtimeEventTypes.PLAYING_ORBAT_UPDATED, "PlayingOrbat", saved.getId(), gameId, saved.getSideId(),
                saved.getVersion(), "Playing ORBAT " + saved.getName() + " was updated.", details,
                Audience.playingOrbat(saved.getId(), gameId, saved.getSideId()));
        return new ChangeResult(saved.getId(), gameId, saved.getSideId(), saved.getVersion(),
                applied.changedNodes(), applied.removedIds());
    }

    /**
     * Rebuilds a draft playing ORBAT from the current standard ORBAT.
     * Nodes that still exist keep their playing id and participation hold.
     * Playing-only nodes stay when their parent is still in the tree.
     */
    @Transactional
    public PlayingOrbat syncFromStandard(Long gameId, Long id, Long version) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT, FunctionalityCodes.MANAGE_ALLIANCE);
        requireGame(gameId);
        PlayingOrbat orbat = playingOrbats.lockByIdAndGameId(id, gameId)
                .orElseThrow(() -> new NotFoundException("Playing ORBAT not found."));
        if (finalized(orbat.getMetadata())) {
            throw new ConflictException(
                    "Re-edit this playing ORBAT before syncing it from the standard ORBAT.");
        }
        if (version == null) {
            throw new BadRequestException("version is required.");
        }
        if (!Objects.equals(orbat.getVersion(), version)) {
            throw new ConflictException("The playing ORBAT was changed by someone else. Reload and try again.");
        }
        Side side = orbat.getSideId() == null ? null : sides.findById(orbat.getSideId()).orElse(null);
        boolean alliance = side != null && SideService.KIND_ALLIANCE.equals(side.getKind());
        List<Map<String, Object>> current = OrbatSupport.nodesOf(orbat.getOrbatJson());
        Map<String, Map<String, Object>> existingBySource = new HashMap<>();
        for (Map<String, Object> node : current) {
            if (node.get("sourceNodeId") instanceof String source && !source.isBlank()) {
                existingBySource.putIfAbsent(source, node);
            }
        }
        List<Map<String, Object>> next = new ArrayList<>();
        if (alliance) {
            Map<String, Object> root = current.stream()
                    .filter(node -> node.get("parentId") == null)
                    .findFirst()
                    .orElseThrow(() -> new BadRequestException("Alliance ORBAT has no root."));
            next.add(new LinkedHashMap<>(root));
            String rootId = String.valueOf(root.get("id"));
            for (AllianceMember member : allianceMembers.findByAllianceSideId(side.getId())) {
                Side memberSide = sides.findById(member.getMemberSideId())
                        .orElseThrow(() -> new BadRequestException("Alliance member side is missing."));
                StandardOrbat standard = standardOrbat(memberSide);
                next.addAll(mergeStandard(OrbatSupport.nodesOf(standard.getOrbatJson()), rootId, existingBySource));
            }
        } else {
            if (side == null) {
                throw new BadRequestException("Playing ORBAT has no side.");
            }
            StandardOrbat standard = standardOrbat(side);
            next.addAll(mergeStandard(OrbatSupport.nodesOf(standard.getOrbatJson()), null, existingBySource));
        }
        keepPlayingOnly(current, next);
        Map<String, Object> document = OrbatSupport.document(next);
        support.validate(document);
        List<Map<String, Object>> arsenals = new ArrayList<>();
        for (StandardOrbat standard : standardOrbats.findAll()) {
            arsenals.add(standard.getMetadata());
        }
        landResources.validateNodesAgainstAllArsenals(document, arsenals);
        orbat.setOrbatJson(document);
        access.currentPrincipal().ifPresent(principal -> orbat.setUpdatedBy(principal.userId()));
        PlayingOrbat saved = playingOrbats.saveAndFlush(orbat);
        if (!users.findByPlayingOrbatId(saved.getId()).isEmpty()) {
            assignUsers(saved);
        }
        activation.reconcile();
        audit.record("UPDATE", "PlayingOrbat", saved.getId(),
                "Playing ORBAT " + saved.getName() + " synced from the standard ORBAT",
                Map.of("gameId", gameId, "version", saved.getVersion()));
        realtime.emit(RealtimeEventTypes.PLAYING_ORBAT_UPDATED, "PlayingOrbat", saved.getId(), gameId, saved.getSideId(),
                saved.getVersion(), "Playing ORBAT " + saved.getName() + " was synced from the standard ORBAT.",
                Map.of("name", saved.getName(), "status", status(saved.getMetadata())),
                Audience.playingOrbat(saved.getId(), gameId, saved.getSideId()));
        return saved;
    }

    private static List<Map<String, Object>> mergeStandard(List<Map<String, Object>> standardNodes, String rootParent,
            Map<String, Map<String, Object>> existingBySource) {
        Map<String, String> ids = new HashMap<>();
        for (Map<String, Object> node : standardNodes) {
            String source = String.valueOf(node.get("id"));
            Map<String, Object> existing = existingBySource.get(source);
            ids.put(source, existing != null && existing.get("id") instanceof String playingId
                    ? playingId
                    : UUID.randomUUID().toString());
        }
        List<Map<String, Object>> copies = new ArrayList<>();
        for (Map<String, Object> node : standardNodes) {
            String source = String.valueOf(node.get("id"));
            Map<String, Object> copy = new LinkedHashMap<>(node);
            copy.put("id", ids.get(source));
            copy.put("sourceNodeId", source);
            Object parent = node.get("parentId");
            copy.put("parentId", parent == null ? rootParent : ids.get(String.valueOf(parent)));
            Map<String, Object> existing = existingBySource.get(source);
            if (existing != null && Boolean.TRUE.equals(existing.get(OrbatSupport.PARTICIPATION_HELD))) {
                copy.put(OrbatSupport.PARTICIPATION_HELD, true);
            } else {
                copy.remove(OrbatSupport.PARTICIPATION_HELD);
            }
            copies.add(copy);
        }
        return copies;
    }

    private static void keepPlayingOnly(List<Map<String, Object>> current, List<Map<String, Object>> next) {
        Set<String> kept = new HashSet<>();
        for (Map<String, Object> node : next) {
            kept.add(String.valueOf(node.get("id")));
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map<String, Object> node : current) {
                String id = String.valueOf(node.get("id"));
                if (kept.contains(id)) {
                    continue;
                }
                if (node.get("sourceNodeId") instanceof String source && !source.isBlank()) {
                    continue;
                }
                Object parent = node.get("parentId");
                if (parent != null && kept.contains(String.valueOf(parent))) {
                    next.add(new LinkedHashMap<>(node));
                    kept.add(id);
                    grew = true;
                }
            }
        }
    }

    @Transactional
    public void delete(Long gameId, Long id) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_PLAYING_ORBAT, FunctionalityCodes.MANAGE_ALLIANCE);
        requireGame(gameId);
        PlayingOrbat orbat = find(gameId, id);
        Side side = orbat.getSideId() == null ? null : sides.findById(orbat.getSideId()).orElse(null);
        boolean alliance = side != null && SideService.KIND_ALLIANCE.equals(side.getKind());
        for (AppUser assigned : users.findByPlayingOrbatId(id)) {
            assigned.setPlayingOrbatId(null);
            assigned.setPlayingNodeId(null);
            users.save(assigned);
        }
        playingOrbats.delete(orbat);
        activation.reconcile();
        if (alliance) {
            allianceMembers.deleteAll(allianceMembers.findByAllianceSideId(side.getId()));
            sides.delete(side);
        }
        audit.record("DELETE", "PlayingOrbat", id,
                alliance ? "Playing ORBAT " + orbat.getName() + " deleted and the alliance was dissolved"
                        : "Playing ORBAT " + orbat.getName() + " deleted",
                Map.of());
        realtime.emit(RealtimeEventTypes.PLAYING_ORBAT_DELETED, "PlayingOrbat", id, gameId, orbat.getSideId(), null,
                "Playing ORBAT " + orbat.getName() + " was deleted.", Map.of("name", orbat.getName()),
                Audience.playingOrbat(id, gameId, orbat.getSideId()));
        if (alliance) {
            realtime.emit(RealtimeEventTypes.ALLIANCE_CHANGED, "Alliance", orbat.getSideId(), gameId, orbat.getSideId(),
                    null, "Alliance " + orbat.getName() + " was dissolved.", Map.of("name", orbat.getName()),
                    Audience.playingOrbat(id, gameId, orbat.getSideId()));
        }
    }

    // ---- alliances

    @Transactional
    public Alliance createAlliance(Long gameId, String name, String colour, String icon, Long themeId,
            List<Long> memberSideIds) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ALLIANCE);
        Game game = requireGame(gameId);
        Set<Long> members = new LinkedHashSet<>(memberSideIds == null ? List.of() : memberSideIds);
        if (members.isEmpty() || members.contains(null)) {
            throw new BadRequestException("memberSideIds must list at least one side.");
        }
        List<Side> memberSides = new ArrayList<>();
        for (Long memberId : members) {
            Side member = sides.findById(memberId)
                    .orElseThrow(() -> new BadRequestException("Side " + memberId + " does not exist."));
            if (!SideService.KIND_SIDE.equals(member.getKind())) {
                throw new BadRequestException("Side " + member.getName() + " is not a side.");
            }
            requireAvailable(gameId, member);
            memberSides.add(member);
        }
        rootCatalogue.ensureSide();
        rootCatalogue.ensureAlliance();
        Map<Long, StandardOrbat> standards = new HashMap<>();
        for (Side member : memberSides) {
            standards.put(member.getId(), standardOrbat(member));
        }

        Side allianceDraft = new Side();
        allianceDraft.setGameId(game.getId());
        allianceDraft.setScenarioId(game.getScenarioId());
        Side alliance = sides.saveAndFlush(sideService.build(allianceDraft, SideService.KIND_ALLIANCE, name,
                "Alliance of " + String.join(", ", memberSides.stream().map(Side::getName).toList()), colour, icon,
                themeId));
        for (Long memberId : members) {
            AllianceMember row = new AllianceMember();
            row.setAllianceSideId(alliance.getId());
            row.setMemberSideId(memberId);
            allianceMembers.save(row);
        }

        Long allianceTypeId = support.idOf(NodeTypeService.CODE_ALLIANCE);
        if (allianceTypeId == null) {
            throw new BadRequestException("The ALLIANCE node type could not be created.");
        }
        Map<String, Object> root = OrbatSupport.rootNode(alliance.getName(), alliance.getId(), allianceTypeId);
        List<Map<String, Object>> nodes = new ArrayList<>();
        nodes.add(root);
        for (Side member : memberSides) {
            nodes.addAll(OrbatSupport.replicate(OrbatSupport.nodesOf(standards.get(member.getId()).getOrbatJson()),
                    (String) root.get("id")));
        }
        PlayingOrbat orbat = new PlayingOrbat();
        orbat.setName(alliance.getName());
        orbat.setSideId(alliance.getId());
        orbat.setGameId(game.getId());
        orbat.setScenarioId(game.getScenarioId());
        orbat.setOrbatJson(OrbatSupport.document(nodes));
        Map<String, Object> metadata = draftMetadata();
        metadata.put("alliance", true);
        metadata.put("memberSideIds", new ArrayList<>(members));
        orbat.setMetadata(metadata);
        support.validate(orbat.getOrbatJson());
        PlayingOrbat savedOrbat = playingOrbats.saveAndFlush(orbat);

        audit.record("CREATE", "Alliance", alliance.getId(), "Alliance " + alliance.getName() + " created",
                Map.of("gameId", gameId, "scenarioId", String.valueOf(game.getScenarioId()), "memberSideIds", new ArrayList<>(members), "playingOrbatId",
                        savedOrbat.getId()));
        realtime.emit(RealtimeEventTypes.ALLIANCE_CHANGED, "Alliance", alliance.getId(), gameId, alliance.getId(),
                savedOrbat.getVersion(), "Alliance " + alliance.getName() + " was created.",
                Map.of("name", alliance.getName(), "playingOrbatId", savedOrbat.getId()),
                Audience.playingOrbat(savedOrbat.getId(), gameId, alliance.getId()));
        realtime.emit(RealtimeEventTypes.PLAYING_ORBAT_CREATED, "PlayingOrbat", savedOrbat.getId(), gameId,
                alliance.getId(), savedOrbat.getVersion(), "Playing ORBAT " + savedOrbat.getName() + " was created.",
                Map.of("name", savedOrbat.getName()), Audience.playingOrbat(savedOrbat.getId(), gameId, alliance.getId()));
        return new Alliance(alliance, new ArrayList<>(members), savedOrbat);
    }

    @Transactional(readOnly = true)
    public List<Alliance> listAlliances(Long gameId) {
        access.requireAnyFunctionality(
                FunctionalityCodes.MANAGE_ALLIANCE,
                FunctionalityCodes.MANAGE_PLAYING_ORBAT,
                FunctionalityCodes.VIEW_ORBAT);
        requireGame(gameId);
        List<Alliance> result = new ArrayList<>();
        for (PlayingOrbat orbat : playingOrbats.findByGameIdOrderByNameAsc(gameId)) {
            Side side = orbat.getSideId() == null ? null : sides.findById(orbat.getSideId()).orElse(null);
            if (side != null && SideService.KIND_ALLIANCE.equals(side.getKind())) {
                List<Long> memberIds = allianceMembers.findByAllianceSideId(side.getId()).stream()
                        .map(AllianceMember::getMemberSideId).toList();
                result.add(new Alliance(side, memberIds, orbat));
            }
        }
        result.sort(java.util.Comparator.comparing((Alliance alliance) -> alliance.side().getName(),
                String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    // ---- helpers

    /**
     * Links users to playing nodes: a user whose standardNodeId equals a node's sourceNodeId receives that
     * playing ORBAT and node. An alliance ORBAT never takes over a user who already plays in another ORBAT of
     * the same game (their own country's one).
     */
    private int assignUsers(PlayingOrbat orbat) {
        Map<String, String> bySource = new HashMap<>();
        for (Map<String, Object> node : OrbatSupport.nodesOf(orbat.getOrbatJson())) {
            if (node.get("sourceNodeId") instanceof String source && node.get("id") instanceof String id) {
                bySource.put(source, id);
            }
        }
        boolean alliance = orbat.getSideId() != null && sides.findById(orbat.getSideId())
                .map(side -> SideService.KIND_ALLIANCE.equals(side.getKind())).orElse(false);
        Set<Long> kept = new HashSet<>();
        int assigned = 0;
        for (AppUser user : users.findByStandardNodeIdIsNotNull()) {
            String playingNode = bySource.get(user.getStandardNodeId());
            if (playingNode == null) {
                continue;
            }
            if (alliance && playsElsewhere(user, orbat)) {
                continue;
            }
            user.setPlayingOrbatId(orbat.getId());
            user.setPlayingNodeId(playingNode);
            users.save(user);
            kept.add(user.getId());
            assigned++;
        }
        for (AppUser user : users.findByPlayingOrbatId(orbat.getId())) {
            if (kept.contains(user.getId())) {
                continue;
            }
            user.setPlayingOrbatId(null);
            user.setPlayingNodeId(null);
            users.save(user);
        }
        return assigned;
    }

    /**
     * A country plays a game in one way: its own playing ORBAT, or inside one alliance. Either row fills the slot.
     */
    private void requireAvailable(Long gameId, Side side) {
        if (playingOrbats.findFirstByGameIdAndSideId(gameId, side.getId()).isPresent()) {
            throw new ConflictException(side.getName() + " already has its own playing ORBAT in this game.");
        }
        for (AllianceMember row : allianceMembers.findByMemberSideId(side.getId())) {
            boolean here = sides.findById(row.getAllianceSideId())
                    .map(alliance -> gameId.equals(alliance.getGameId()))
                    .orElse(false);
            if (here) {
                throw new ConflictException(side.getName() + " already plays in this game as part of an alliance.");
            }
        }
    }

    private static boolean finalized(Map<String, Object> metadata) {
        return metadata != null && OrbatSupport.STATUS_FINALIZED.equals(metadata.get("status"));
    }

    private boolean playsElsewhere(AppUser user, PlayingOrbat orbat) {
        if (user.getPlayingOrbatId() == null || user.getPlayingOrbatId().equals(orbat.getId())) {
            return false;
        }
        return playingOrbats.findById(user.getPlayingOrbatId())
                .map(other -> Objects.equals(other.getGameId(), orbat.getGameId()))
                .orElse(false);
    }

    private StandardOrbat standardOrbat(Side side) {
        rootCatalogue.ensureSide();
        StandardOrbat created = standardOrbatService.createRootIfAbsent(side);
        if (created == null) {
            throw new BadRequestException("Side " + side.getName() + " has no standard ORBAT.");
        }
        return created;
    }

    private static String status(Map<String, Object> metadata) {
        Object raw = metadata.get("status");
        if (raw == null) {
            return OrbatSupport.STATUS_DRAFT;
        }
        String value = raw instanceof String text ? text.trim().toLowerCase(Locale.ROOT) : "";
        if (!value.equals(OrbatSupport.STATUS_DRAFT) && !value.equals(OrbatSupport.STATUS_FINALIZED)) {
            throw new BadRequestException("metadata.status must be draft or finalized.");
        }
        return value;
    }

    private static Map<String, Object> draftMetadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("status", OrbatSupport.STATUS_DRAFT);
        return metadata;
    }

    /** Finds the playing ORBAT and checks that it belongs to the game in the path. */
    private PlayingOrbat find(Long gameId, Long id) {
        return playingOrbats.findById(id).filter(orbat -> gameId.equals(orbat.getGameId()))
                .orElseThrow(() -> new NotFoundException("Playing ORBAT not found."));
    }

    private Game requireGame(Long gameId) {
        return games.findById(gameId).orElseThrow(() -> new NotFoundException("Game not found."));
    }

    public record Alliance(Side side, List<Long> memberSideIds, PlayingOrbat playingOrbat) {
    }
}
