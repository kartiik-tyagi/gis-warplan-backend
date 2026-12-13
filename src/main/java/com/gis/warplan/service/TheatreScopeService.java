package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.domain.PlayingOrbat;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class TheatreScopeService {

    public static final String THEATRE_CODE = "THEATRE";

    private final PlayingOrbatRepository playingOrbats;
    private final NodeTypeRepository nodeTypes;
    private final OrbatSupport orbatSupport;

    public TheatreScopeService(PlayingOrbatRepository playingOrbats, NodeTypeRepository nodeTypes,
            OrbatSupport orbatSupport) {
        this.playingOrbats = playingOrbats;
        this.nodeTypes = nodeTypes;
        this.orbatSupport = orbatSupport;
    }

    public record TheatreRef(String playingNodeId, String label, Long sideId) {
    }

    public record NodeRef(String playingNodeId, String label, Long sideId) {
    }

    @Transactional(readOnly = true)
    public List<TheatreRef> theatresForMarkedUser(AppUser user, Long gameId) {
        if (user.getPlayingOrbatId() == null || user.getPlayingNodeId() == null || user.getPlayingNodeId().isBlank()) {
            return List.of();
        }
        PlayingOrbat orbat = playingOrbats.findById(user.getPlayingOrbatId())
                .orElseThrow(() -> new NotFoundException("Playing ORBAT not found."));
        if (!gameId.equals(orbat.getGameId())) {
            return List.of();
        }
        return descendantTheatres(orbat, user.getPlayingNodeId());
    }

    @Transactional(readOnly = true)
    public Optional<TheatreRef> requireAllowedTheatre(AppUser user, Long gameId, String theatrePlayingNodeId) {
        return theatresForMarkedUser(user, gameId).stream()
                .filter(ref -> ref.playingNodeId().equals(theatrePlayingNodeId))
                .findFirst();
    }

    /**
     * Direct children of a theatre the caller is allowed to use. Used when a Theatre Commander
     * addresses an instruction to GOC / AOC / FOC / Naval air (or any other direct child).
     */
    @Transactional(readOnly = true)
    public List<NodeRef> directChildrenOfTheatre(AppUser user, Long gameId, String theatrePlayingNodeId) {
        TheatreRef theatre = requireAllowedTheatre(user, gameId, theatrePlayingNodeId)
                .orElseThrow(() -> new ForbiddenException("You cannot use that theatre."));
        if (user.getPlayingOrbatId() == null) {
            return List.of();
        }
        PlayingOrbat orbat = playingOrbats.findById(user.getPlayingOrbatId())
                .orElseThrow(() -> new NotFoundException("Playing ORBAT not found."));
        if (!gameId.equals(orbat.getGameId())) {
            return List.of();
        }
        List<Map<String, Object>> nodes = OrbatSupport.nodesOf(orbat.getOrbatJson());
        List<NodeRef> children = new ArrayList<>();
        for (Map<String, Object> node : nodes) {
            Object parent = node.get("parentId");
            if (!(parent instanceof String parentId) || !theatre.playingNodeId().equals(parentId)) {
                continue;
            }
            Object id = node.get("id");
            if (!(id instanceof String nodeId) || nodeId.isBlank()) {
                continue;
            }
            children.add(new NodeRef(nodeId, String.valueOf(node.get("name")),
                    OrbatSupport.asLong(node.get("homeSideId"))));
        }
        children.sort((a, b) -> a.label().compareToIgnoreCase(b.label()));
        return children;
    }

    @Transactional(readOnly = true)
    public Long homeSideOfMarkedSeat(AppUser user) {
        if (user.getPlayingOrbatId() == null || user.getPlayingNodeId() == null) {
            return null;
        }
        PlayingOrbat orbat = playingOrbats.findById(user.getPlayingOrbatId()).orElse(null);
        if (orbat == null) {
            return null;
        }
        for (Map<String, Object> node : OrbatSupport.nodesOf(orbat.getOrbatJson())) {
            if (user.getPlayingNodeId().equals(node.get("id"))) {
                return OrbatSupport.asLong(node.get("homeSideId"));
            }
        }
        return null;
    }

    private List<TheatreRef> descendantTheatres(PlayingOrbat orbat, String anchorNodeId) {
        List<Map<String, Object>> nodes = OrbatSupport.nodesOf(orbat.getOrbatJson());
        Map<String, List<String>> children = new HashMap<>();
        Map<String, Map<String, Object>> byId = new HashMap<>();
        for (Map<String, Object> node : nodes) {
            String id = String.valueOf(node.get("id"));
            byId.put(id, node);
            Object parent = node.get("parentId");
            if (parent instanceof String parentId && !parentId.isBlank()) {
                children.computeIfAbsent(parentId, key -> new ArrayList<>()).add(id);
            }
        }
        if (!byId.containsKey(anchorNodeId)) {
            throw new BadRequestException("Your marked seat was not found on the playing ORBAT.");
        }
        Long theatreTypeId = orbatSupport.idOf(THEATRE_CODE);
        Map<Long, String> typeCodes = new HashMap<>();
        for (NodeType type : nodeTypes.findAll()) {
            typeCodes.put(type.getId(), type.getCode());
        }
        Set<String> subtree = new HashSet<>();
        collectSubtree(anchorNodeId, children, subtree);
        List<TheatreRef> result = new ArrayList<>();
        for (String nodeId : subtree) {
            Map<String, Object> node = byId.get(nodeId);
            Long typeId = OrbatSupport.asLong(node.get("nodeTypeId"));
            if (theatreTypeId != null && theatreTypeId.equals(typeId)) {
                result.add(new TheatreRef(nodeId, String.valueOf(node.get("name")),
                        OrbatSupport.asLong(node.get("homeSideId"))));
            } else if (theatreTypeId == null && THEATRE_CODE.equals(typeCodes.get(typeId))) {
                result.add(new TheatreRef(nodeId, String.valueOf(node.get("name")),
                        OrbatSupport.asLong(node.get("homeSideId"))));
            }
        }
        result.sort((a, b) -> a.label().compareToIgnoreCase(b.label()));
        return result;
    }

    private static void collectSubtree(String nodeId, Map<String, List<String>> children, Set<String> seen) {
        if (!seen.add(nodeId)) {
            return;
        }
        for (String child : children.getOrDefault(nodeId, List.of())) {
            collectSubtree(child, children, seen);
        }
    }
}