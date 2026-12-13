package com.gis.warplan.service;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.NationalMilitaryAim;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.GameRepository;
import com.gis.warplan.repository.NationalMilitaryAimRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentAttachment.StoredAttachment;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class NationalMilitaryAimService {

    private static final Logger log = LogManager.getLogger(NationalMilitaryAimService.class);

    private final NationalMilitaryAimRepository aims;
    private final GameRepository games;
    private final SideRepository sides;
    private final AccessService access;
    private final AuditService audit;
    private final ExerciseDocumentAttachment attachments;
    private final ExerciseDocumentFileService documentFiles;
    private final ExerciseReadScopeService readScope;

    public NationalMilitaryAimService(NationalMilitaryAimRepository aims, GameRepository games, SideRepository sides,
            AccessService access, AuditService audit, ExerciseDocumentAttachment attachments,
            ExerciseDocumentFileService documentFiles, ExerciseReadScopeService readScope) {
        this.aims = aims;
        this.games = games;
        this.sides = sides;
        this.access = access;
        this.audit = audit;
        this.attachments = attachments;
        this.documentFiles = documentFiles;
        this.readScope = readScope;
    }

    @Transactional(readOnly = true)
    public List<NationalMilitaryAim> list(Long gameId) {
        requireRead();
        requireGame(gameId);
        return filterByReadScope(aims.findByGameIdOrderByIdDesc(gameId));
    }

    @Transactional(readOnly = true)
    public NationalMilitaryAim get(Long id) {
        requireRead();
        NationalMilitaryAim row = find(id);
        requireReadableSide(row.getSideId());
        return row;
    }

    public ExerciseDocumentFileService.LegacyAttachment legacyAttachment(NationalMilitaryAim row) {
        return new ExerciseDocumentFileService.LegacyAttachment(row.getAttachmentAssetId(), row.getAttachedFile(),
                () -> {
                    row.setAttachmentAssetId(null);
                    row.setAttachedFile(null);
                    aims.save(row);
                });
    }

    @Transactional
    public ExerciseDocumentFileService.FileView addFile(Long id, MultipartFile file) throws IOException {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        return documentFiles.add(ExerciseDocumentOwnerType.NATIONAL_AIM, id, file, legacyAttachment(row));
    }

    @Transactional
    public void removeFile(Long id, Long fileId) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        documentFiles.delete(ExerciseDocumentOwnerType.NATIONAL_AIM, id, fileId, legacyAttachment(row));
    }

    @Transactional
    public NationalMilitaryAim create(Long gameId, Long sideId, String nationalAim, String militaryAim) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        requireGame(gameId);
        requireCountrySide(sideId);
        access.requireSideScope(sideId);
        NationalMilitaryAim row = new NationalMilitaryAim();
        row.setGameId(gameId);
        row.setSideId(sideId);
        row.setNationalAim(blankToNull(nationalAim));
        row.setMilitaryAim(blankToNull(militaryAim));
        access.currentPrincipal().ifPresent(principal -> row.setCreatedBy(principal.userId()));
        NationalMilitaryAim saved = aims.save(row);
        log.info("national_aim.created id={} gameId={} sideId={}", saved.getId(), gameId, sideId);
        audit.record("CREATE", "NationalMilitaryAim", saved.getId(), "National and Military Aim created",
                Map.of("gameId", gameId, "sideId", sideId));
        return saved;
    }

    @Transactional
    public NationalMilitaryAim update(Long id, Long sideId, String nationalAim, String militaryAim) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        requireCountrySide(sideId);
        access.requireSideScope(sideId);
        row.setSideId(sideId);
        row.setNationalAim(blankToNull(nationalAim));
        row.setMilitaryAim(blankToNull(militaryAim));
        NationalMilitaryAim saved = aims.save(row);
        log.info("national_aim.updated id={}", saved.getId());
        audit.record("UPDATE", "NationalMilitaryAim", saved.getId(), "National and Military Aim updated",
                Map.of("sideId", sideId));
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        documentFiles.purge(ExerciseDocumentOwnerType.NATIONAL_AIM, id);
        attachments.deleteQuietly(row.getAttachmentAssetId());
        aims.delete(row);
        log.info("national_aim.deleted id={}", id);
        audit.record("DELETE", "NationalMilitaryAim", id, "National and Military Aim deleted", Map.of());
    }

    @Transactional
    public String storeAttachment(Long id, MultipartFile file) throws IOException {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        StoredAttachment stored = attachments.store(file, row.getAttachmentAssetId());
        row.setAttachmentAssetId(stored.assetId());
        row.setAttachedFile(stored.displayName());
        aims.save(row);
        log.info("national_aim.attachment.stored id={} assetId={}", id, stored.assetId());
        audit.record("UPLOAD", "NationalMilitaryAim", id, "Attachment uploaded " + stored.displayName(),
                Map.of("file", stored.displayName()));
        return stored.displayName();
    }

    @Transactional(readOnly = true)
    public AttachmentContent readAttachment(Long id) {
        requireRead();
        NationalMilitaryAim row = find(id);
        requireReadableSide(row.getSideId());
        return attachments.read(row.getAttachmentAssetId(), row.getAttachedFile());
    }

    @Transactional
    public void clearAttachment(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM);
        NationalMilitaryAim row = find(id);
        access.requireSideScope(row.getSideId());
        attachments.deleteQuietly(row.getAttachmentAssetId());
        row.setAttachmentAssetId(null);
        row.setAttachedFile(null);
        aims.save(row);
        log.info("national_aim.attachment.cleared id={}", id);
        audit.record("DELETE", "NationalMilitaryAimAttachment", id, "Attachment removed", Map.of());
    }

    /** Removes every aim of a game (called when the game is deleted). */
    @Transactional
    public void purgeGame(Long gameId) {
        for (NationalMilitaryAim row : aims.findByGameId(gameId)) {
            documentFiles.purge(ExerciseDocumentOwnerType.NATIONAL_AIM, row.getId());
            attachments.deleteQuietly(row.getAttachmentAssetId());
            aims.delete(row);
        }
    }

    public boolean existsForSide(Long sideId) {
        return aims.existsBySideId(sideId);
    }

    private void requireRead() {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_GAME, FunctionalityCodes.MANAGE_NATIONAL_AIM,
                FunctionalityCodes.VIEW_NATIONAL_AIM);
    }

    private List<NationalMilitaryAim> filterByReadScope(List<NationalMilitaryAim> rows) {
        List<NationalMilitaryAim> filtered = rows;
        var sideFilter = readScope.sideFilterForReads();
        if (sideFilter.isPresent()) {
            Long side = sideFilter.get();
            filtered = filtered.stream().filter(row -> side.equals(row.getSideId())).toList();
        } else if (access.isSideScoped()) {
            Long own = access.administeredSideId();
            filtered = filtered.stream().filter(row -> own != null && own.equals(row.getSideId())).toList();
        }
        return filtered;
    }

    private void requireReadableSide(Long sideId) {
        if (access.isSideScoped()) {
            access.requireSideScope(sideId);
            return;
        }
        readScope.sideFilterForReads().ifPresent(filter -> {
            if (!filter.equals(sideId)) {
                throw new ForbiddenException("You can only view aims for your side.");
            }
        });
    }

    private NationalMilitaryAim find(Long id) {
        return aims.findById(id).orElseThrow(() -> new NotFoundException("National and Military Aim not found."));
    }

    private void requireGame(Long gameId) {
        if (!games.existsById(gameId)) {
            throw new NotFoundException("Game not found.");
        }
    }

    private void requireCountrySide(Long sideId) {
        if (sideId == null) {
            throw new BadRequestException("Side is required.");
        }
        Side side = sides.findById(sideId).orElseThrow(() -> new NotFoundException("Side not found."));
        if (!SideService.KIND_SIDE.equals(side.getKind())) {
            throw new BadRequestException("Choose a country side.");
        }
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }
}
