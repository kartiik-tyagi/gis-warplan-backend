package com.gis.warplan.domain;

import java.util.Locale;

public enum AssetKind {
    ICON("icons"),
    IMAGE("images"),
    DOCUMENT("documents"),
    OTHER("others"),
    APPLICATION("application");

    private final String folder;

    AssetKind(String folder) {
        this.folder = folder;
    }

    public String folder() {
        return folder;
    }

    public static AssetKind fromQuery(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "icon", "icons", "symbol", "symbols" -> ICON;
            case "image", "images" -> IMAGE;
            case "document", "documents", "file", "files" -> DOCUMENT;
            case "other", "others" -> OTHER;
            case "application" -> APPLICATION;
            default -> {
                try {
                    yield AssetKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException exception) {
                    yield null;
                }
            }
        };
    }
}
