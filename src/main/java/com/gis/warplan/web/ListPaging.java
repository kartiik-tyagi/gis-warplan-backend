package com.gis.warplan.web;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** Shared search helpers for list endpoints that page in memory after access filtering. */
public final class ListPaging {

    private ListPaging() {
    }

    public static boolean matches(String query, Object... values) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (values == null) {
            return false;
        }
        for (Object value : values) {
            if (value != null && String.valueOf(value).toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsId(List<Long> ids, Long id) {
        if (ids == null || ids.isEmpty()) {
            return true;
        }
        if (id == null) {
            return false;
        }
        return ids.stream().anyMatch(item -> item != null && item.longValue() == id.longValue());
    }

    public static List<Long> numbers(Object raw) {
        if (!(raw instanceof Collection<?> items)) {
            return List.of();
        }
        return items.stream().map(ListPaging::asLong).filter(id -> id != null).toList();
    }

    public static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    public static double asDouble(Object value) {
        if (value instanceof Number number) {
            double parsed = number.doubleValue();
            return Double.isFinite(parsed) && parsed >= 0 ? parsed : 0;
        }
        if (value == null || String.valueOf(value).isBlank()) {
            return 0;
        }
        try {
            double parsed = Double.parseDouble(String.valueOf(value).trim());
            return Double.isFinite(parsed) && parsed >= 0 ? parsed : 0;
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    public static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
