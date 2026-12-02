package com.gis.warplan.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.AuditService;
import com.gis.warplan.service.FileEditorService;
import com.gis.warplan.service.FileEditorService.DirectoryListing;
import com.gis.warplan.service.FileEditorService.FileDocument;
import com.gis.warplan.service.FileEditorService.ValidationResult;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/v1/file-editor")
public class FileEditorController {

    private final FileEditorService fileEditor;
    private final AccessService access;
    private final AuditService audit;

    public FileEditorController(FileEditorService fileEditor, AccessService access, AuditService audit) {
        this.fileEditor = fileEditor;
        this.access = access;
        this.audit = audit;
    }

    @GetMapping("/list")
    public DirectoryListing list(
            @RequestParam(value = "path", required = false, defaultValue = "") String path,
            @RequestParam(value = "search", required = false, defaultValue = "") String search) {
        access.requirePrincipal();
        return fileEditor.list(path, search);
    }

    @GetMapping("/read")
    public FileDocument read(@RequestParam("path") String path) {
        access.requirePrincipal();
        return fileEditor.read(path);
    }

    @PutMapping("/save")
    public FileDocument save(@Valid @RequestBody SaveRequest request) {
        access.requirePrincipal();
        FileDocument saved = fileEditor.save(
                request.path(),
                request.content(),
                request.version(),
                Boolean.TRUE.equals(request.forceSave()));
        audit.record("UPDATE", "FileEditor", null, "File saved " + saved.path(),
                Map.of("path", saved.path(), "size", saved.size()));
        return saved;
    }

    @PostMapping("/save-as")
    public ResponseEntity<FileDocument> saveAs(@Valid @RequestBody SaveAsRequest request) {
        access.requirePrincipal();
        FileDocument saved = fileEditor.saveAs(
                request.path(),
                request.content(),
                Boolean.TRUE.equals(request.overwrite()),
                Boolean.TRUE.equals(request.forceSave()));
        audit.record("CREATE", "FileEditor", null, "File saved as " + saved.path(),
                Map.of("path", saved.path(), "size", saved.size()));
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PostMapping("/validate")
    public ValidationResult validate(@Valid @RequestBody ValidateRequest request) {
        access.requirePrincipal();
        return fileEditor.validate(request.format(), request.content());
    }

    public record SaveRequest(
            @NotBlank String path,
            @NotNull String content,
            String version,
            Boolean forceSave) {}

    public record SaveAsRequest(
            @NotBlank String path,
            @NotNull String content,
            Boolean overwrite,
            Boolean forceSave) {}

    public record ValidateRequest(
            @NotBlank String format,
            @NotNull String content) {}
}
