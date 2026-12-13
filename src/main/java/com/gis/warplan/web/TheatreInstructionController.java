package com.gis.warplan.web;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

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
import com.gis.warplan.domain.TheatreInstruction;
import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;
import com.gis.warplan.service.ExerciseDocumentFileService;
import com.gis.warplan.service.ExerciseDocumentFileService.FileView;
import com.gis.warplan.service.TheatreInstructionService;
import com.gis.warplan.service.TheatreScopeService.NodeRef;
import com.gis.warplan.service.TheatreScopeService.TheatreRef;

import static com.gis.warplan.web.ExerciseDocumentFilesSupport.asDownload;
import static com.gis.warplan.web.ExerciseDocumentFilesSupport.parseFileId;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1")
public class TheatreInstructionController {

    private final TheatreInstructionService instructions;
    private final ExerciseDocumentFileService files;

    public TheatreInstructionController(TheatreInstructionService instructions, ExerciseDocumentFileService files) {
        this.instructions = instructions;
        this.files = files;
    }

    @GetMapping("/games/{gameId}/theatre-theatres")
    public List<TheatreResponse> theatres(@PathVariable Long gameId) {
        return instructions.listTheatres(gameId).stream().map(TheatreResponse::of).toList();
    }

    @GetMapping("/games/{gameId}/theatre-addressees")
    public List<NodeResponse> addressees(@PathVariable Long gameId,
            @RequestParam String theatrePlayingNodeId) {
        return instructions.listAddressees(gameId, theatrePlayingNodeId).stream().map(NodeResponse::of).toList();
    }

    @GetMapping("/games/{gameId}/theatre-instructions")
    public List<InstructionResponse> list(@PathVariable Long gameId,
            @RequestParam(required = false) String theatrePlayingNodeId) {
        return instructions.list(gameId, theatrePlayingNodeId).stream().map(InstructionResponse::of).toList();
    }

    @PostMapping("/games/{gameId}/theatre-instructions")
    public ResponseEntity<InstructionResponse> create(@PathVariable Long gameId,
            @Valid @RequestBody InstructionRequest request) {
        TheatreInstruction created = instructions.create(gameId, request.theatrePlayingNodeId(),
                request.addresseePlayingNodeIds(), request.issueDateTime(), request.missionStatement(),
                request.coordInstructions(), request.specialInstructions(), request.remarks());
        return ResponseEntity.status(HttpStatus.CREATED).body(InstructionResponse.of(created));
    }

    @GetMapping("/theatre-instructions/{id}")
    public InstructionResponse get(@PathVariable Long id) {
        return InstructionResponse.of(instructions.get(id));
    }

    @PutMapping("/theatre-instructions/{id}")
    public InstructionResponse update(@PathVariable Long id, @Valid @RequestBody InstructionUpdateRequest request) {
        return InstructionResponse.of(instructions.update(id, request.addresseePlayingNodeIds(),
                request.issueDateTime(), request.missionStatement(), request.coordInstructions(),
                request.specialInstructions(), request.remarks()));
    }

    @DeleteMapping("/theatre-instructions/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        instructions.delete(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/theatre-instructions/{id}/files")
    public List<FileResponse> listFiles(@PathVariable Long id) {
        TheatreInstruction row = instructions.get(id);
        return files.list(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, row.getId(), null).stream()
                .map(FileResponse::of).toList();
    }

    @PostMapping(path = "/theatre-instructions/{id}/files", consumes = "multipart/form-data")
    public ResponseEntity<FileResponse> uploadFile(@PathVariable Long id, @RequestParam("file") MultipartFile file)
            throws IOException {
        TheatreInstruction row = instructions.get(id);
        FileView stored = files.add(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, row.getId(), file, null);
        return ResponseEntity.status(HttpStatus.CREATED).body(FileResponse.of(stored));
    }

    @GetMapping("/theatre-instructions/{id}/files/{fileId}")
    public ResponseEntity<byte[]> downloadFile(@PathVariable Long id, @PathVariable String fileId) {
        TheatreInstruction row = instructions.get(id);
        AttachmentContent content = files.read(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, row.getId(),
                parseFileId(fileId), null);
        return asDownload(content);
    }

    @DeleteMapping("/theatre-instructions/{id}/files/{fileId}")
    public ResponseEntity<Void> deleteFile(@PathVariable Long id, @PathVariable String fileId) {
        TheatreInstruction row = instructions.get(id);
        files.delete(ExerciseDocumentOwnerType.THEATRE_INSTRUCTION, row.getId(), parseFileId(fileId), null);
        return ResponseEntity.noContent().build();
    }

    public record InstructionRequest(
            @jakarta.validation.constraints.NotBlank String theatrePlayingNodeId,
            @NotEmpty List<@jakarta.validation.constraints.NotBlank String> addresseePlayingNodeIds,
            LocalDateTime issueDateTime,
            @Size(max = 100000) String missionStatement,
            @Size(max = 100000) String coordInstructions,
            @Size(max = 100000) String specialInstructions,
            @Size(max = 100000) String remarks) {
    }

    public record InstructionUpdateRequest(
            List<@jakarta.validation.constraints.NotBlank String> addresseePlayingNodeIds,
            LocalDateTime issueDateTime,
            @Size(max = 100000) String missionStatement,
            @Size(max = 100000) String coordInstructions,
            @Size(max = 100000) String specialInstructions,
            @Size(max = 100000) String remarks) {
    }

    public record TheatreResponse(String playingNodeId, String label, Long sideId) {
        static TheatreResponse of(TheatreRef ref) {
            return new TheatreResponse(ref.playingNodeId(), ref.label(), ref.sideId());
        }
    }

    public record NodeResponse(String playingNodeId, String label, Long sideId) {
        static NodeResponse of(NodeRef ref) {
            return new NodeResponse(ref.playingNodeId(), ref.label(), ref.sideId());
        }
    }

    public record InstructionResponse(Long id, Long gameId, Long scenarioId, Long sideId, String theatrePlayingNodeId,
            String theatreLabel, List<Map<String, Object>> addressees, LocalDateTime issueDateTime,
            String missionStatement, String coordInstructions, String specialInstructions, String remarks,
            Instant createdAt, Instant updatedAt, Long createdBy) {

        static InstructionResponse of(TheatreInstruction row) {
            return new InstructionResponse(row.getId(), row.getGameId(), row.getScenarioId(), row.getSideId(),
                    row.getTheatrePlayingNodeId(), row.getTheatreLabel(), row.getAddressees(), row.getIssueDateTime(),
                    row.getMissionStatement(), row.getCoordInstructions(), row.getSpecialInstructions(),
                    row.getRemarks(), row.getCreatedAt(), row.getUpdatedAt(), row.getCreatedBy());
        }
    }

    public record FileResponse(Long id, String displayName, Instant createdAt) {
        static FileResponse of(FileView view) {
            return new FileResponse(view.id(), view.displayName(), view.createdAt());
        }
    }
}
