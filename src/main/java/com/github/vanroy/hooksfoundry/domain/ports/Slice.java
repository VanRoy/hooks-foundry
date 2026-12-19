package com.github.vanroy.hooksfoundry.domain.ports;

import java.util.List;

/**
 * One page of a search result. {@code hasMore} is computed by fetching one extra row,
 * so no count query is needed on large tables.
 */
public record Slice<T>(List<T> items, int page, int size, boolean hasMore) {

    public boolean hasPrevious() {
        return page > 0;
    }

    /** Trim the extra probe row fetched to compute {@code hasMore}. */
    public static <T> Slice<T> of(List<T> fetched, int page, int size) {
        boolean hasMore = fetched.size() > size;
        return new Slice<>(hasMore ? fetched.subList(0, size) : fetched, page, size, hasMore);
    }
}
