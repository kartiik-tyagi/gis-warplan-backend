package com.gis.warplan.service;

import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.gis.warplan.domain.Asset;
import com.gis.warplan.domain.AssetKind;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.NotFoundException;

/**
 * Shared one-file attachment helpers for RM directives and national/military aims.
 */
@Component
public class ExerciseDocumentAttachment {

    public record AttachmentContent(byte[] bytes, MediaType mediaType, String fileName, boolean inline) {
    }

    public record StoredAttachment(Long assetId, String displayName) {
    }

    private final AssetService assets;

    public ExerciseDocumentAttachment(AssetService assets) {
        this.assets = assets;
    }

    public StoredAttachment store(MultipartFile file, Long previousAssetId) throws IOException {
        return store(file, previousAssetId, AssetService.Destination.sharedArea());
    }

    public StoredAttachment store(MultipartFile file, Long previousAssetId, AssetService.Destination destination)
            throws IOException {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Choose a file to upload.");
        }
        String original = file.getOriginalFilename();
        AssetKind kind = AssetService.kindForScenario(original);
        if (kind == null) {
            throw new BadRequestException("Allowed types: txt, doc, docx, pdf, jpg, png, gif, webp.");
        }
        Asset stored = assets.storeOwned(kind, original, file.getBytes(), destination);
        if (previousAssetId != null) {
            assets.deleteQuietly(previousAssetId);
        }
        return new StoredAttachment(stored.getId(), stored.displayName());
    }

    public AttachmentContent read(Long assetId, String displayName) {
        if (assetId == null) {
            throw new NotFoundException("This record has no attachment.");
        }
        AssetService.AssetContent content = assets.read(assetId);
        String name = displayName == null || displayName.isBlank() ? content.fileName() : displayName;
        return new AttachmentContent(content.bytes(), content.mediaType(), name, content.inline());
    }

    public void deleteQuietly(Long assetId) {
        assets.deleteQuietly(assetId);
    }
}
