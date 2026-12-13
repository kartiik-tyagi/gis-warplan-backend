package com.gis.warplan.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.CoscInstruction;
import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Game;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.CoscInstructionRepository;
import com.gis.warplan.repository.GameRepository;
import com.gis.warplan.service.TheatreScopeService.TheatreRef;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class CoscInstructionService {

    private static final Logger log = LogManager.getLogger(CoscInstructionService.class);

    private final CoscInstructionRepository instructions;
    private final GameRepository games;
    private final AppUserRepository users;
    private final AccessService access;
    private final AuditService audit;
    private final TheatreScopeService theatres;
    private final ExerciseDocumentFileService files;

    public CoscInstructionService(CoscInstructionRepository instructions, GameRepository games,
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
        AppUser user = requireCaller();
        return theatres.theatresForMarkedUser(user, gameId);
    }

    @Transactional(readOnly = true)
    public List<CoscInstruction> list(Long gameId, String theatrePlayingNodeId) {
        requireViewOrManage();
        requireGame(gameId);
        AppUser user = requireCaller();
        List<CoscInstruction> rows = theatrePlayingNodeId == null || theatrePlayingNodeId.isBlank()
                ? instructions.findByGameIdOrderByIssueDateTimeDescIdDesc(gameId)
                : instructions.findByGameIdAndTheatrePlayingNodeIdOrderByIssueDateTimeDescIdDesc(gameId,
                        theatrePlayingNodeId);
        return rows.stream().filter(row -> canAccessTheatre(user, gameId, row.getTheatrePlayingNodeId())).toList();
    }

    @Transactional(readOnly = true)
    public CoscInstruction get(Long id) {
        requireViewOrManage();
        CoscInstruction row = find(id);
        requireCallerAccess(row);
        return row;
    }

    @Transactional(readOnly = true)
    public boolean canManage() {
        return access.hasFunctionality(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS);
    }

    @Transactional
    public CoscInstruction create(Long gameId, String theatrePlayingNodeId, LocalDateTime issueDateTime,
            String missionStatement, String coordInstructions, String specialInstructions, String remarks) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS);
        Game game = requireGame(gameId);
        AppUser user = requireCaller();
        TheatreRef theatre = theatres.requireAllowedTheatre(user, gameId, theatrePlayingNodeId)
                .orElseThrow(() -> new ForbiddenException("You cannot issue instructions for that theatre."));
        CoscInstruction row = new CoscInstruction();
        row.setGameId(gameId);
        row.setScenarioId(game.getScenarioId());
        row.setSideId(theatre.sideId());
        row.setTheatrePlayingNodeId(theatre.playingNodeId());
        row.setTheatreLabel(theatre.label());
        row.setIssueDateTime(issueDateTime);
        row.setMissionStatement(blankToNull(missionStatement));
        row.setCoordInstructions(blankToNull(coordInstructions));
        row.setSpecialInstructions(blankToNull(specialInstructions));
        row.setRemarks(blankToNull(remarks));
        access.currentPrincipal().ifPresent(principal -> row.setCreatedBy(principal.userId()));
        CoscInstruction saved = instructions.save(row);
        log.info("cosc_instruction.created id={} gameId={} theatre={}", saved.getId(), gameId, theatrePlayingNodeId);
        audit.record("CREATE", "CoscInstruction", saved.getId(), "COSC instruction created",
                Map.of("gameId", gameId, "theatrePlayingNodeId", theatrePlayingNodeId));
        return saved;
    }

    @Transactional
    public CoscInstruction update(Long id, LocalDateTime issueDateTime, String missionStatement,
            String coordInstructions, String specialInstructions, String remarks) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS);
        CoscInstruction row = find(id);
        requireCallerAccess(row);
        row.setIssueDateTime(issueDateTime);
        row.setMissionStatement(blankToNull(missionStatement));
        row.setCoordInstructions(blankToNull(coordInstructions));
        row.setSpecialInstructions(blankToNull(specialInstructions));
        row.setRemarks(blankToNull(remarks));
        CoscInstruction saved = instructions.save(row);
        log.info("cosc_instruction.updated id={}", saved.getId());
        audit.record("UPDATE", "CoscInstruction", saved.getId(), "COSC instruction updated", Map.of());
        return saved;
    }

    @Transactional
    public void purgeGame(Long gameId) {
        for (CoscInstruction row : instructions.findByGameIdOrderByIssueDateTimeDescIdDesc(gameId)) {
            files.purge(ExerciseDocumentOwnerType.COSC_INSTRUCTION, row.getId());
            instructions.delete(row);
        }
    }

    @Transactional
    public void delete(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS);
        CoscInstruction row = find(id);
        requireCallerAccess(row);
        files.purge(ExerciseDocumentOwnerType.COSC_INSTRUCTION, id);
        instructions.delete(row);
        log.info("cosc_instruction.deleted id={}", id);
        audit.record("DELETE", "CoscInstruction", id, "COSC instruction deleted", Map.of());
    }

    private CoscInstruction find(Long id) {
        return instructions.findById(id).orElseThrow(() -> new NotFoundException("COSC instruction not found."));
    }

    private Game requireGame(Long gameId) {
        return games.findById(gameId).orElseThrow(() -> new NotFoundException("Game not found."));
    }

    private AppUser requireCaller() {
        Long userId = access.requirePrincipal().userId();
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found."));
    }

    private void requireCallerAccess(CoscInstruction row) {
        if (!canAccessTheatre(requireCaller(), row.getGameId(), row.getTheatrePlayingNodeId())) {
            throw new ForbiddenException("You cannot access this instruction.");
        }
    }

    private boolean canAccessTheatre(AppUser user, Long gameId, String theatrePlayingNodeId) {
        return theatres.requireAllowedTheatre(user, gameId, theatrePlayingNodeId).isPresent();
    }

    private void requireViewOrManage() {
        access.requireAnyFunctionality(
                FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS,
                FunctionalityCodes.VIEW_COSC_INSTRUCTIONS);
    }

    private void requireManage() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }
}