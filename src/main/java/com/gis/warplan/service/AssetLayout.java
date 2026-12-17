package com.gis.warplan.service;

import java.util.Locale;
import java.util.Set;

import com.gis.warplan.domain.AssetKind;

/**
 * Folder names for the asset store. Paths are relative to the configurable base folder.
 */
public final class AssetLayout {

    public static final String SHARED = "Shared";
    public static final String SYMBOLS = "Symbols";
    public static final String IMAGES = "Images";
    public static final String FILES = "Files";
    public static final String OTHERS = "Others";
    public static final String APPLICATION = "Application";

    public static final Set<String> SHARED_FOLDERS = Set.of(SYMBOLS, IMAGES, FILES, OTHERS, APPLICATION);
    public static final Set<String> SIDE_FOLDERS = Set.of(SYMBOLS, IMAGES, FILES, OTHERS);

    private AssetLayout() {
    }

    public static String kindFolder(AssetKind kind) {
        if (kind == null) {
            return OTHERS;
        }
        return switch (kind) {
            case ICON -> SYMBOLS;
            case IMAGE -> IMAGES;
            case DOCUMENT -> FILES;
            case OTHER -> OTHERS;
            case APPLICATION -> APPLICATION;
        };
    }

    public static AssetKind kindForFolder(String folder) {
        if (folder == null) {
            return null;
        }
        return switch (folder) {
            case SYMBOLS -> AssetKind.ICON;
            case IMAGES -> AssetKind.IMAGE;
            case FILES -> AssetKind.DOCUMENT;
            case OTHERS -> AssetKind.OTHER;
            case APPLICATION -> AssetKind.APPLICATION;
            default -> null;
        };
    }

    /** Folder name stored on a country side. Illegal path characters become underscore. */
    public static String sanitizeFolderName(String name) {
        String value = name == null ? "" : name.trim();
        value = value.replaceAll("[<>:\"/\\\\|?*\\u0000-\\u001F]", "_");
        value = value.replaceAll("[. ]+$", "");
        value = value.replaceAll("^[. ]+", "");
        if (value.isBlank() || value.equals(".") || value.equals("..") || SHARED.equalsIgnoreCase(value)) {
            return "Side";
        }
        if (value.length() > 120) {
            value = value.substring(0, 120).replaceAll("[. ]+$", "");
        }
        return value.isBlank() ? "Side" : value;
    }

    public static boolean isManagedKey(String storageKey, Set<String> sideFolders) {
        if (storageKey == null || storageKey.isBlank()) {
            return false;
        }
        String key = storageKey.replace('\\', '/');
        String[] parts = key.split("/");
        if (parts.length < 3) {
            return false;
        }
        if (SHARED.equals(parts[0])) {
            return SHARED_FOLDERS.contains(parts[1]);
        }
        return sideFolders != null && sideFolders.contains(parts[0]) && SIDE_FOLDERS.contains(parts[1]);
    }

    public static String prefix(boolean shared, String sideFolder, AssetKind kind) {
        String root = shared ? SHARED : sideFolder;
        return root + "/" + kindFolder(kind) + "/";
    }

    public static boolean matchesQuery(String query, String... values) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        for (String value : values) {
            if (value != null && value.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
