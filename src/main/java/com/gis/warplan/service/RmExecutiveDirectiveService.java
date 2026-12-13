package com.gis.warplan.service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.RmExecutiveDirective;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.RmExecutiveDirectiveRepository;
import com.gis.warplan.repository.ScenarioRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentAttachment.StoredAttachment;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class RmExecutiveDirectiveService {

    private static final Logger log = LogManager.getLogger(RmExecutiveDirectiveService.class);

    private final RmExecutiveDirectiveRepository directives;
    private final ScenarioRepository scenarios;
    private final SideRepository sides;
    private final AccessService access;
    private final AuditService audit;
    private final ExerciseDocumentAttachment attachments;
    private final ExerciseDocumentFileService documentFiles;
    private final ExerciseReadScopeService readScope;

    public RmExecutiveDirectiveService(RmExecutiveDirectiveRepository directives, ScenarioRepository scenarios,
            SideRepository sides, AccessService access, AuditService audit, ExerciseDocumentAttachment attachments,
            ExerciseDocumentFileService documentFiles, ExerciseReadScopeService readScope) {
        this.directives = directives;
        this.scenarios = scenarios;
        this.sides = sides;
        this.access = access;
        this.audit = audit;
        this.attachments = attachments;
        this.documentFiles = documentFiles;
        this.readScope = readScope;
    }

    @Transactional(readOnly = true)
    public List<RmExecutiveDirective> list(Long scenarioId) {
        requireRead();
        requireScenario(scenarioId);
        return filterByReadScope(directives.findByScenarioIdOrderByDateTimeDescIdDesc(scenarioId));
    }

    @Transactional(readOnly = true)
    public RmExecutiveDirective get(Long id) {
        requireRead();
        RmExecutiveDirective row = find(id);
        requireReadableSide(row.getSideId());
        return row;
    }

    public ExerciseDocumentFileService.LegacyAttachment legacyAttachment(RmExecutiveDirective row) {
        return new ExerciseDocumentFileService.LegacyAttachment(row.getAttachmentAssetId(), row.getAttachedFile(),
                () -> {
                    row.setAttachmentAssetId(null);
                    row.setAttachedFile(null);
                    directives.save(row);
                });
    }

    @Transactional
    public ExerciseDocumentFileService.FileView addFile(Long id, MultipartFile file) throws IOException {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        return documentFiles.add(ExerciseDocumentOwnerType.RM_DIRECTIVE, id, file, legacyAttachment(row));
    }

    @Transactional
    public void removeFile(Long id, Long fileId) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        documentFiles.delete(ExerciseDocumentOwnerType.RM_DIRECTIVE, id, fileId, legacyAttachment(row));
    }

    @Transactional
    public RmExecutiveDirective create(Long scenarioId, Long sideId, LocalDateTime dateTime, String directive) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        requireScenario(scenarioId);
        requireCountrySide(sideId);
        access.requireSideScope(sideId);
        RmExecutiveDirective row = new RmExecutiveDirective();
        row.setScenarioId(scenarioId);
        row.setSideId(sideId);
        row.setDateTime(dateTime);
        row.setDirective(blankToNull(directive));
        access.currentPrincipal().ifPresent(principal -> row.setCreatedBy(principal.userId()));
        RmExecutiveDirective saved = directives.save(row);
        log.info("rm_directive.created id={} scenarioId={} sideId={}", saved.getId(), scenarioId, sideId);
        audit.record("CREATE", "RmExecutiveDirective", saved.getId(), "RM Executive Directive created",
                Map.of("scenarioId", scenarioId, "sideId", sideId));
        return saved;
    }

    @Transactional
    public RmExecutiveDirective update(Long id, Long sideId, LocalDateTime dateTime, String directive) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        requireCountrySide(sideId);
        access.requireSideScope(sideId);
        row.setSideId(sideId);
        row.setDateTime(dateTime);
        row.setDirective(blankToNull(directive));
        RmExecutiveDirective saved = directives.save(row);
        log.info("rm_directive.updated id={}", saved.getId());
        audit.record("UPDATE", "RmExecutiveDirective", saved.getId(), "RM Executive Directive updated",
                Map.of("sideId", sideId));
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        documentFiles.purge(ExerciseDocumentOwnerType.RM_DIRECTIVE, id);
        attachments.deleteQuietly(row.getAttachmentAssetId());
        directives.delete(row);
        log.info("rm_directive.deleted id={}", id);
        audit.record("DELETE", "RmExecutiveDirective", id, "RM Executive Directive deleted", Map.of());
    }

    @Transactional
    public String storeAttachment(Long id, MultipartFile file) throws IOException {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        StoredAttachment stored = attachments.store(file, row.getAttachmentAssetId());
        row.setAttachmentAssetId(stored.assetId());
        row.setAttachedFile(stored.displayName());
        directives.save(row);
        log.info("rm_directive.attachment.stored id={} assetId={}", id, stored.assetId());
        audit.record("UPLOAD", "RmExecutiveDirective", id, "Attachment uploaded " + stored.displayName(),
                Map.of("file", stored.displayName()));
        return stored.displayName();
    }

    @Transactional(readOnly = true)
    public AttachmentContent readAttachment(Long id) {
        requireRead();
        RmExecutiveDirective row = find(id);
        requireReadableSide(row.getSideId());
        return attachments.read(row.getAttachmentAssetId(), row.getAttachedFile());
    }

    @Transactional
    public void clearAttachment(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES);
        RmExecutiveDirective row = find(id);
        access.requireSideScope(row.getSideId());
        attachments.deleteQuietly(row.getAttachmentAssetId());
        row.setAttachmentAssetId(null);
        row.setAttachedFile(null);
        directives.save(row);
        log.info("rm_directive.attachment.cleared id={}", id);
        audit.record("DELETE", "RmExecutiveDirectiveAttachment", id, "Attachment removed", Map.of());
    }

    /** Removes every directive of a scenario (called when the scenario is deleted). */
    @Transactional
    public void purgeScenario(Long scenarioId) {
        for (RmExecutiveDirective row : directives.findByScenarioId(scenarioId)) {
            documentFiles.purge(ExerciseDocumentOwnerType.RM_DIRECTIVE, row.getId());
            attachments.deleteQuietly(row.getAttachmentAssetId());
            directives.delete(row);
        }
    }

    public boolean existsForSide(Long sideId) {
        return directives.existsBySideId(sideId);
    }

    private void requireRead() {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_SCENARIO, FunctionalityCodes.MANAGE_RM_DIRECTIVES,
                FunctionalityCodes.VIEW_RM_DIRECTIVES);
    }

    private List<RmExecutiveDirective> filterByReadScope(List<RmExecutiveDirective> rows) {
        List<RmExecutiveDirective> filtered = rows;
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
                throw new ForbiddenException("You can only view directives for your side.");
            }
        });
    }

    private RmExecutiveDirective find(Long id) {
        return directives.findById(id).orElseThrow(() -> new NotFoundException("RM Executive Directive not found."));
    }

    private void requireScenario(Long scenarioId) {
        if (!scenarios.existsById(scenarioId)) {
            throw new NotFoundException("Scenario not found.");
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
