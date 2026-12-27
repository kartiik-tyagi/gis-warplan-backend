package com.gis.warplan.web;

import java.util.List;

/** One page of a list. {@code page} is zero-based. */
public record PageResponse<T>(List<T> items, int page, int size, long total) {

    public static final int MAX_SIZE = 100;

    public static void require(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new BadRequestException("page must be 0 or more and size between 1 and " + MAX_SIZE + ".");
        }
    }

    public static <T> PageResponse<T> slice(List<T> rows, int page, int size) {
        require(page, size);
        List<T> source = rows == null ? List.of() : rows;
        int from = Math.min(page * size, source.size());
        int to = Math.min(from + size, source.size());
        return new PageResponse<>(List.copyOf(source.subList(from, to)), page, size, source.size());
    }
}
