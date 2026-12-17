package com.gis.warplan.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.gis.warplan.domain.CoscInstruction;
import com.gis.warplan.domain.ExerciseDocumentFile;
import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.NationalMilitaryAim;
import com.gis.warplan.domain.RmExecutiveDirective;
import com.gis.warplan.domain.TheatreInstruction;
import com.gis.warplan.repository.CoscInstructionRepository;
import com.gis.warplan.repository.ExerciseDocumentFileRepository;
import com.gis.warplan.repository.NationalMilitaryAimRepository;
import com.gis.warplan.repository.RmExecutiveDirectiveRepository;
import com.gis.warplan.repository.TheatreInstructionRepository;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentAttachment.StoredAttachment;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class ExerciseDocumentFileService {

    private static final Logger log = LogManager.getLogger(ExerciseDocumentFileService.class);

    private final ExerciseDocumentFileRepository files;
    private final ExerciseDocumentAttachment attachment;
    private final AccessService access;
    private final AuditService audit;
    private final RmExecutiveDirectiveRepository directives;
    private final NationalMilitaryAimRepository aims;
    private final CoscInstructionRepository cosc;
    private final TheatreInstructionRepository theatres;

    public ExerciseDocumentFileService(ExerciseDocumentFileRepository files, ExerciseDocumentAttachment attachment,
            AccessService access, AuditService audit, RmExecutiveDirectiveRepository directives,
            NationalMilitaryAimRepository aims, CoscInstructionRepository cosc, TheatreInstructionRepository theatres) {
        this.files = files;
        this.attachment = attachment;
        this.access = access;
        this.audit = audit;
        this.directives = directives;
        this.aims = aims;
        this.cosc = cosc;
        this.theatres = theatres;
    }

    @Transactional(readOnly = true)
    public List<FileView> list(ExerciseDocumentOwnerType ownerType, Long ownerId, LegacyAttachment legacy) {
        List<FileView> rows = new ArrayList<>();
        for (ExerciseDocumentFile row : files.findByOwnerTypeAndOwnerIdOrderByIdAsc(ownerType, ownerId)) {
            rows.add(new FileView(row.getId(), row.getDisplayName(), row.getCreatedAt()));
        }
        if (rows.isEmpty() && legacy != null && legacy.assetId() != null) {
            rows.add(new FileView(null, legacy.displayName(), null));
        }
        rows.sort((left, right) -> String.valueOf(left.displayName() == null ? "" : left.displayName())
                .compareToIgnoreCase(String.valueOf(right.displayName() == null ? "" : right.displayName())));
        return rows;
    }

    @Transactional
    public FileView add(ExerciseDocumentOwnerType ownerType, Long ownerId, MultipartFile upload, LegacyAttachment legacy)
            throws IOException {
        if (legacy != null && legacy.assetId() != null
                && files.countByOwnerTypeAndOwnerId(ownerType, ownerId) == 0) {
            migrateLegacy(ownerType, ownerId, legacy);
        }
        StoredAttachment stored = attachment.store(upload, null, destination(ownerType, ownerId));
        ExerciseDocumentFile row = new ExerciseDocumentFile();
        row.setOwnerType(ownerType);
        row.setOwnerId(ownerId);
        row.setAssetId(stored.assetId());
        row.setDisplayName(stored.displayName());
        access.currentPrincipal().ifPresent(principal -> row.setCreatedBy(principal.userId()));
        ExerciseDocumentFile saved = files.save(row);
        log.info("exercise_file.added type={} ownerId={} fileId={}", ownerType, ownerId, saved.getId());
        audit.record("UPLOAD", ownerType.name(), ownerId, "File " + saved.getDisplayName() + " uploaded",
                java.util.Map.of("fileId", saved.getId()));
        return new FileView(saved.getId(), saved.getDisplayName(), saved.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public AttachmentContent read(ExerciseDocumentOwnerType ownerType, Long ownerId, Long fileId,
            LegacyAttachment legacy) {
        if (fileId == null) {
            if (legacy == null || legacy.assetId() == null) {
                throw new NotFoundException("File not found.");
            }
            return attachment.read(legacy.assetId(), legacy.displayName());
        }
        ExerciseDocumentFile row = files.findById(fileId)
                .filter(file -> ownerType.equals(file.getOwnerType()) && ownerId.equals(file.getOwnerId()))
                .orElseThrow(() -> new NotFoundException("File not found."));
        return attachment.read(row.getAssetId(), row.getDisplayName());
    }

    @Transactional
    public void delete(ExerciseDocumentOwnerType ownerType, Long ownerId, Long fileId, LegacyAttachment legacy) {
        if (fileId == null) {
            if (legacy == null || legacy.clearLegacy() == null) {
                throw new NotFoundException("File not found.");
            }
            legacy.clearLegacy().run();
            return;
        }
        ExerciseDocumentFile row = files.findById(fileId)
                .filter(file -> ownerType.equals(file.getOwnerType()) && ownerId.equals(file.getOwnerId()))
                .orElseThrow(() -> new NotFoundException("File not found."));
        attachment.deleteQuietly(row.getAssetId());
        files.delete(row);
        log.info("exercise_file.deleted type={} ownerId={} fileId={}", ownerType, ownerId, fileId);
        audit.record("DELETE", ownerType.name(), ownerId, "File removed", java.util.Map.of("fileId", fileId));
    }

    @Transactional
    public void purge(ExerciseDocumentOwnerType ownerType, Long ownerId) {
        for (ExerciseDocumentFile row : files.findByOwnerTypeAndOwnerIdOrderByIdAsc(ownerType, ownerId)) {
            attachment.deleteQuietly(row.getAssetId());
            files.delete(row);
        }
    }

    @Transactional
    public void migrateLegacy(ExerciseDocumentOwnerType ownerType, Long ownerId, LegacyAttachment legacy) {
        if (legacy == null || legacy.assetId() == null) {
            return;
        }
        if (files.existsByOwnerTypeAndOwnerId(ownerType, ownerId)) {
            return;
        }
        ExerciseDocumentFile row = new ExerciseDocumentFile();
        row.setOwnerType(ownerType);
        row.setOwnerId(ownerId);
        row.setAssetId(legacy.assetId());
        row.setDisplayName(legacy.displayName() == null ? "attachment" : legacy.displayName());
        files.save(row);
        log.info("exercise_file.legacy_migrated type={} ownerId={}", ownerType, ownerId);
    }

    private AssetService.Destination destination(ExerciseDocumentOwnerType ownerType, Long ownerId) {
        Long sideId = switch (ownerType) {
            case SCENARIO -> null;
            case RM_DIRECTIVE -> directives.findById(ownerId).map(RmExecutiveDirective::getSideId).orElse(null);
            case NATIONAL_AIM -> aims.findById(ownerId).map(NationalMilitaryAim::getSideId).orElse(null);
            case COSC_INSTRUCTION -> cosc.findById(ownerId).map(CoscInstruction::getSideId).orElse(null);
            case THEATRE_INSTRUCTION -> theatres.findById(ownerId).map(TheatreInstruction::getSideId).orElse(null);
        };
        if (sideId == null) {
            return AssetService.Destination.sharedArea();
        }
        return AssetService.Destination.side(sideId);
    }

    public record FileView(Long id, String displayName, java.time.Instant createdAt) {
    }

    /** Supplies legacy single-file columns until they are cleared after migration. */
    public record LegacyAttachment(Long assetId, String displayName, Runnable clearLegacy) {
    }
}