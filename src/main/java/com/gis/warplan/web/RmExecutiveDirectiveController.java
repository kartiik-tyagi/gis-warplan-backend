package com.gis.warplan.web;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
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
import com.gis.warplan.domain.RmExecutiveDirective;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentFileService;
import com.gis.warplan.service.ExerciseDocumentFileService.FileView;
import com.gis.warplan.service.RmExecutiveDirectiveService;
import com.gis.warplan.service.SideService;

import static com.gis.warplan.web.ExerciseDocumentFilesSupport.asDownload;
import static com.gis.warplan.web.ExerciseDocumentFilesSupport.parseFileId;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1")
public class RmExecutiveDirectiveController {

    private final RmExecutiveDirectiveService directives;
    private final SideService sides;
    private final ExerciseDocumentFileService documentFiles;

    public RmExecutiveDirectiveController(RmExecutiveDirectiveService directives, SideService sides,
            ExerciseDocumentFileService documentFiles) {
        this.directives = directives;
        this.sides = sides;
        this.documentFiles = documentFiles;
    }

    @GetMapping("/scenarios/{scenarioId}/directives")
    public List<DirectiveResponse> list(@PathVariable Long scenarioId) {
        return directives.list(scenarioId).stream().map(this::toResponse).toList();
    }

    @PostMapping("/scenarios/{scenarioId}/directives")
    public ResponseEntity<DirectiveResponse> create(@PathVariable Long scenarioId,
            @Valid @RequestBody DirectiveRequest request) {
        RmExecutiveDirective created = directives.create(scenarioId, request.sideId(), request.dateTime(),
                request.directive());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(created));
    }

    @GetMapping("/directives/{id}")
    public DirectiveResponse get(@PathVariable Long id) {
        return toResponse(directives.get(id));
    }

    @PutMapping("/directives/{id}")
    public DirectiveResponse update(@PathVariable Long id, @Valid @RequestBody DirectiveRequest request) {
        return toResponse(directives.update(id, request.sideId(), request.dateTime(), request.directive()));
    }

    @DeleteMapping("/directives/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        directives.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/directives/{id}/attachment", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> uploadAttachment(@PathVariable Long id,
            @RequestParam("file") MultipartFile file) throws IOException {
        String stored = directives.storeAttachment(id, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("attachedFile", stored));
    }

    @GetMapping("/directives/{id}/attachment")
    public ResponseEntity<byte[]> downloadAttachment(@PathVariable Long id) {
        AttachmentContent content = directives.readAttachment(id);
        return asDownload(content);
    }

    @GetMapping("/directives/{id}/files")
    public List<FileResponse> listFiles(@PathVariable Long id) {
        RmExecutiveDirective row = directives.get(id);
        return documentFiles.list(ExerciseDocumentOwnerType.RM_DIRECTIVE, id, directives.legacyAttachment(row))
                .stream()
                .map(FileResponse::of)
                .toList();
    }

    @PostMapping(path = "/directives/{id}/files", consumes = "multipart/form-data")
    public ResponseEntity<FileResponse> uploadFile(@PathVariable Long id, @RequestParam("file") MultipartFile file)
            throws IOException {
        FileView stored = directives.addFile(id, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(FileResponse.of(stored));
    }

    @GetMapping("/directives/{id}/files/{fileId}")
    public ResponseEntity<byte[]> downloadFile(@PathVariable Long id, @PathVariable String fileId) {
        RmExecutiveDirective row = directives.get(id);
        AttachmentContent content = documentFiles.read(ExerciseDocumentOwnerType.RM_DIRECTIVE, id, parseFileId(fileId),
                directives.legacyAttachment(row));
        return asDownload(content);
    }

    @DeleteMapping("/directives/{id}/files/{fileId}")
    public ResponseEntity<Void> deleteFile(@PathVariable Long id, @PathVariable String fileId) {
        directives.removeFile(id, parseFileId(fileId));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/directives/{id}/attachment")
    public ResponseEntity<Void> deleteAttachment(@PathVariable Long id) {
        directives.clearAttachment(id);
        return ResponseEntity.noContent().build();
    }

    public record DirectiveRequest(
            @NotNull Long sideId,
            LocalDateTime dateTime,
            @Size(max = 100000) String directive) {
    }

    public record DirectiveResponse(Long id, Long scenarioId, Long sideId, String sideName, LocalDateTime dateTime,
            String directive, String attachedFile, Instant createdAt, Instant updatedAt, Long createdBy) {
    }

    public record FileResponse(Long id, String displayName, Instant createdAt) {
        static FileResponse of(FileView view) {
            return new FileResponse(view.id(), view.displayName(), view.createdAt());
        }
    }

    private DirectiveResponse toResponse(RmExecutiveDirective row) {
        String sideName = sides.list().stream()
                .filter(side -> side.getId().equals(row.getSideId()))
                .map(side -> side.getName())
                .findFirst()
                .orElse(null);
        return new DirectiveResponse(row.getId(), row.getScenarioId(), row.getSideId(), sideName, row.getDateTime(),
                row.getDirective(), row.getAttachedFile(), row.getCreatedAt(), row.getUpdatedAt(), row.getCreatedBy());
    }
}
