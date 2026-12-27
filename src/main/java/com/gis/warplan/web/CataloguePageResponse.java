package com.gis.warplan.web;

import java.util.List;
import java.util.Map;

/** Paged standard-data catalogue. {@code orbatMissing} is true when the side has no standard ORBAT. */
public record CataloguePageResponse(
        List<Map<String, Object>> items,
        int page,
        int size,
        long total,
        boolean orbatMissing) {

    public static CataloguePageResponse missing(int page, int size) {
        PageResponse.require(page, size);
        return new CataloguePageResponse(List.of(), page, size, 0, true);
    }

    public static CataloguePageResponse of(List<Map<String, Object>> rows, int page, int size) {
        PageResponse<Map<String, Object>> sliced = PageResponse.slice(rows, page, size);
        return new CataloguePageResponse(sliced.items(), sliced.page(), sliced.size(), sliced.total(), false);
    }
}
