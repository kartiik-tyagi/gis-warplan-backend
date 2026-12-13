package com.gis.warplan.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import com.gis.warplan.service.ExerciseDocumentAttachment.AttachmentContent;

/** Shared HTTP helpers for multi-file exercise document endpoints. */
public final class ExerciseDocumentFilesSupport {

    private ExerciseDocumentFilesSupport() {
    }

    public static Long parseFileId(String fileId) {
        if (fileId == null || fileId.isBlank() || "legacy".equalsIgnoreCase(fileId)) {
            return null;
        }
        try {
            return Long.parseLong(fileId);
        } catch (NumberFormatException exception) {
            throw new BadRequestException("Invalid file id.");
        }
    }

    public static ResponseEntity<byte[]> asDownload(AttachmentContent content) {
        String disposition = (content.inline() ? "inline" : "attachment") + "; filename=\"" + content.fileName()
                + "\"";
        return ResponseEntity.ok()
                .contentType(content.mediaType())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-cache")
                .body(content.bytes());
    }
}