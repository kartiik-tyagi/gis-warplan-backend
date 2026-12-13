package com.gis.warplan.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Game;
import com.gis.warplan.domain.TheatreInstruction;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.GameRepository;
import com.gis.warplan.repository.TheatreInstructionRepository;
import com.gis.warplan.service.TheatreScopeService.NodeRef;
import com.gis.warplan.service.TheatreScopeService.TheatreRef;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class TheatreInstructionService {

    private static final Logger log = LogManager.getLogger(TheatreInstructionService.class);

    private final TheatreInstructionRepository instructions;
    private final GameRepository games;
    private final AppUserRepository users;
    private final AccessService access;
    private final AuditService audit;
    private final TheatreScopeService theatres;
    private final ExerciseDocumentFileService files;

    public TheatreInstructionService(TheatreInstructionRepository instructions, GameRepository games,
            AppUserRepository users, AccessService access, AuditService audit, TheatreScopeService theatres,
            ExerciseDocumentFileService files) {
        this.instructions = instructions;
        this.games = games;
        this.users = users;
        this.access = access;
        this.audit = audit;
        this.theatres = theatres;
        this.files = files;
    }

    @Transactional(readOnly = true)
    public List<TheatreRef> listTheatres(Long gameId) {
        requireManage();
        requireGame(gameId);
        return theatres.theatresForMarkedUser(requireCaller(), gameId);
    }

    @Transactional(readOnly = true)
    public List<NodeRef> listAddressees(Long gameId, String theatrePlayingNodeId) {
        requireManage();
        requireGame(gameId);
        return theatres.directChildrenOfTheatre(requireCaller(), gameId, theatrePlayingNodeId);
    }

    @Transactional(readOnly = true)
    public List<TheatreInstruction> list(Long gameId, String theatrePlayingNodeId) {
        requireManage();
        requireGame(gameId);
        AppUser user = requireCaller();
        List<TheatreInstruction> rows = theatrePlayingNodeId == null || theatrePlayingNodeId.isBlank()
                ? instructions.findByGameIdOrderByIssueDateTimeDescIdDesc(gameId)
                : instructions.findByGameIdAndTheatrePlayingNodeIdOrderByIssueDateTimeDescIdDesc(gameId,
                        theatrePlayingNodeId);
        return rows.stream().filter(row -> canAccessTheatre(user, gameId, row.getTheatrePlayingNodeId())).toList();
    }

    @Transactional(readOnly = true)
    public TheatreInstruction get(Long id) {
        requireManage();
        TheatreInstruction row = find(id);
        requireCallerAccess(row);
        return row;
    }

    @Transactional
    public TheatreInstruction create(Long gameId, String theatrePlayingNodeId, List<String> addresseeNodeIds,
            LocalDateTime issueDateTime, String missionStatement, String coordInstructions,
            String specialInstructions, String remarks) {
        requireManage();
        Game game = requireGame(gameId);
        AppUser user = requireCaller();
        TheatreRef theatre = theatres.requireAllowedTheatre(user, gameId, theatrePlayingNodeId)
                .orElseThrow(() -> new ForbiddenException("You cannot issue instructions for that theatre."));
        List<Map<String, Object>> addressees = resolveAddressees(user, gameId, theatrePlayingNodeId, addresseeNodeIds);
        TheatreInstruction row = new TheatreInstruction();
        row.setGameId(gameId);
        row.setScenarioId(game.getScenarioId());
        row.setSideId(theatre.sideId());
        row.setTheatrePlayingNodeId(theatre.playingNodeId());
        row.setTheatreLabel(theatre.label());
        row.setAddressees(addressees);
        row.setIssueDateTime(issueDateTime);
        row.setMissionStatement(blankToNull(missionStatement));
        row.setCoordInstructions(blankToNull(coordInstructions));
        row.setSpecialInstructions(blankToNull(specialInstructions));
        row.setRemarks(blankToNull(remarks));
        access.currentPrincipal().ifPresent(principal -> row.setCreatedBy(principal.userId()));
        TheatreInstruction saved = instructions.save(row);
        log.info("theatre_instruction.created id={} gameId={} theatre={} addressees={}", saved.getId(), gameId,
                theatrePlayingNodeId, addressees.size());
        audit.record("CREATE", "TheatreInstruction", saved.getId(), "Theatre instruction created",
                Map.of("gameId", gameId, "theatrePlayingNodeId", theatrePlayingNodeId, "addressees",
                        addressees.size()));
        return saved;
    }

    @Transactional
    public TheatreInstruction update(Long id, List<String> addresseeNodeIds, LocalDateTime issueDateTime,
            String missionStatement, String coordInstructions, String specialInstructions, String remarks) {
        requireManage();
        TheatreInstruction row = find(id);
        requireCallerAccess(row);
        if (addresseeNodeIds != null) {
            row.setAddressees(resolveAddressees(requireCaller(), row.getGameId(), row.getTheatrePlayingNodeId(),
                    addresseeNodeIds));
        }
        row.setIssueDateTime(issueDateTime);
        row.setMissionStatement(blankToNull(missionStatement));
        row.setCoordInstructions(blankToNull(coordInstructions));
        row.setSpecialInstructions(blankToNull(specialInstructions));
        row.setRemarks(blankToNull(remarks));
        TheatreInstruction saved = instructions.save(row);
        log.info("theatre_instruction.updated id={}", saved.getId());
        audit.record("UPDATE", "TheatreInstruction", saved.getId(), "Theatre instruction updated", Map.of());
        return saved;
    }

    @Transactional
    public void purgeGame(Long gameId) {
        for (TheatreInstruction row : instructions.findByGameIdOrderByIssueDateTimeDescIdDesc(gameId)) {
            files.purge(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, row.getId());
            instructions.delete(row);
        }
    }

    @Transactional
    public void delete(Long id) {
        requireManage();
        TheatreInstruction row = find(id);
        requireCallerAccess(row);
        files.purge(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, id);
        instructions.delete(row);
        log.info("theatre_instruction.deleted id={}", id);
        audit.record("DELETE", "TheatreInstruction", id, "Theatre instruction deleted", Map.of());
    }

    private List<Map<String, Object>> resolveAddressees(AppUser user, Long gameId, String theatrePlayingNodeId,
            List<String> addresseeNodeIds) {
        if (addresseeNodeIds == null || addresseeNodeIds.isEmpty()) {
            throw new BadRequestException("Select at least one direct child of the theatre.");
        }
        List<NodeRef> allowed = theatres.directChildrenOfTheatre(user, gameId, theatrePlayingNodeId);
        Map<String, NodeRef> byId = new LinkedHashMap<>();
        for (NodeRef child : allowed) {
            byId.put(child.playingNodeId(), child);
        }
        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> addressees = new ArrayList<>();
        for (String raw : addresseeNodeIds) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String nodeId = raw.trim();
            if (!seen.add(nodeId)) {
                continue;
            }
            NodeRef child = byId.get(nodeId);
            if (child == null) {
                throw new BadRequestException("Addressee " + nodeId + " is not a direct child of that theatre.");
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("playingNodeId", child.playingNodeId());
            entry.put("label", child.label());
            addressees.add(entry);
        }
        if (addressees.isEmpty()) {
            throw new BadRequestException("Select at least one direct child of the theatre.");
        }
        return addressees;
    }

    private TheatreInstruction find(Long id) {
        return instructions.findById(id).orElseThrow(() -> new NotFoundException("Theatre instruction not found."));
    }

    private Game requireGame(Long gameId) {
        return games.findById(gameId).orElseThrow(() -> new NotFoundException("Game not found."));
    }

    private AppUser requireCaller() {
        Long userId = access.requirePrincipal().userId();
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found."));
    }

    private void requireCallerAccess(TheatreInstruction row) {
        if (!canAccessTheatre(requireCaller(), row.getGameId(), row.getTheatrePlayingNodeId())) {
            throw new ForbiddenException("You cannot access this instruction.");
        }
    }

    private boolean canAccessTheatre(AppUser user, Long gameId, String theatrePlayingNodeId) {
        return theatres.requireAllowedTheatre(user, gameId, theatrePlayingNodeId).isPresent();
    }

    private void requireManage() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_THEATRE_INSTRUCTIONS);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }
}
