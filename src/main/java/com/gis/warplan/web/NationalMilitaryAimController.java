package com.gis.warplan.web;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.NationalMilitaryAim;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentFileService;
import com.gis.warplan.service.ExerciseDocumentFileService.FileView;
import com.gis.warplan.service.NationalMilitaryAimService;
import com.gis.warplan.service.SideService;

import static com.gis.warplan.web.ExerciseDocumentFilesSupport.asDownload;
import static com.gis.warplan.web.ExerciseDocumentFilesSupport.parseFileId;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1")
public class NationalMilitaryAimController {

    private final NationalMilitaryAimService aims;
    private final SideService sides;
    private final ExerciseDocumentFileService documentFiles;

    public NationalMilitaryAimController(NationalMilitaryAimService aims, SideService sides,
            ExerciseDocumentFileService documentFiles) {
        this.aims = aims;
        this.sides = sides;
        this.documentFiles = documentFiles;
    }

    @GetMapping("/games/{gameId}/aims")
    public List<AimResponse> list(@PathVariable Long gameId) {
        return aims.list(gameId).stream().map(this::toResponse).toList();
    }

    @PostMapping("/games/{gameId}/aims")
    public ResponseEntity<AimResponse> create(@PathVariable Long gameId, @Valid @RequestBody AimRequest request) {
        NationalMilitaryAim created = aims.create(gameId, request.sideId(), request.nationalAim(),
                request.militaryAim());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(created));
    }

    @GetMapping("/aims/{id}")
    public AimResponse get(@PathVariable Long id) {
        return toResponse(aims.get(id));
    }

    @PutMapping("/aims/{id}")
    public AimResponse update(@PathVariable Long id, @Valid @RequestBody AimRequest request) {
        return toResponse(aims.update(id, request.sideId(), request.nationalAim(), request.militaryAim()));
    }

    @DeleteMapping("/aims/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        aims.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/aims/{id}/attachment", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> uploadAttachment(@PathVariable Long id,
            @RequestParam("file") MultipartFile file) throws IOException {
        String stored = aims.storeAttachment(id, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("attachedFile", stored));
    }

    @GetMapping("/aims/{id}/attachment")
    public ResponseEntity<byte[]> downloadAttachment(@PathVariable Long id) {
        AttachmentContent content = aims.readAttachment(id);
        return asDownload(content);
    }

    @GetMapping("/aims/{id}/files")
    public List<FileResponse> listFiles(@PathVariable Long id) {
        NationalMilitaryAim row = aims.get(id);
        return documentFiles.list(ExerciseDocumentOwnerType.NATIONAL_AIM, id, aims.legacyAttachment(row)).stream()
                .map(FileResponse::of)
                .toList();
    }

    @PostMapping(path = "/aims/{id}/files", consumes = "multipart/form-data")
    public ResponseEntity<FileResponse> uploadFile(@PathVariable Long id, @RequestParam("file") MultipartFile file)
            throws IOException {
        FileView stored = aims.addFile(id, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(FileResponse.of(stored));
    }

    @GetMapping("/aims/{id}/files/{fileId}")
    public ResponseEntity<byte[]> downloadFile(@PathVariable Long id, @PathVariable String fileId) {
        NationalMilitaryAim row = aims.get(id);
        AttachmentContent content = documentFiles.read(ExerciseDocumentOwnerType.NATIONAL_AIM, id, parseFileId(fileId),
                aims.legacyAttachment(row));
        return asDownload(content);
    }

    @DeleteMapping("/aims/{id}/files/{fileId}")
    public ResponseEntity<Void> deleteFile(@PathVariable Long id, @PathVariable String fileId) {
        aims.removeFile(id, parseFileId(fileId));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/aims/{id}/attachment")
    public ResponseEntity<Void> deleteAttachment(@PathVariable Long id) {
        aims.clearAttachment(id);
        return ResponseEntity.noContent().build();
    }

    public record AimRequest(
            @NotNull Long sideId,
            @Size(max = 100000) String nationalAim,
            @Size(max = 100000) String militaryAim) {
    }

    public record AimResponse(Long id, Long gameId, Long sideId, String sideName, String nationalAim,
            String militaryAim, String attachedFile, Instant createdAt, Instant updatedAt, Long createdBy) {
    }

    public record FileResponse(Long id, String displayName, Instant createdAt) {
        static FileResponse of(FileView view) {
            return new FileResponse(view.id(), view.displayName(), view.createdAt());
        }
    }

    private AimResponse toResponse(NationalMilitaryAim row) {
        String sideName = sides.list().stream()
                .filter(side -> side.getId().equals(row.getSideId()))
                .map(side -> side.getName())
                .findFirst()
                .orElse(null);
        return new AimResponse(row.getId(), row.getGameId(), row.getSideId(), sideName, row.getNationalAim(),
                row.getMilitaryAim(), row.getAttachedFile(), row.getCreatedAt(), row.getUpdatedAt(),
                row.getCreatedBy());
    }
}
