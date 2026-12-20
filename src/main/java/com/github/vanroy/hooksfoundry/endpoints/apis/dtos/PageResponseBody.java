package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.github.vanroy.hooksfoundry.domain.ports.Slice;

import java.util.List;
import java.util.function.Function;

/**
 * One page of results, newest first.
 *
 * @param page    0-based page number
 * @param hasMore whether the next page has results
 */
public record PageResponseBody<T>(List<T> items, int page, int size, boolean hasMore) {

    public static <S, T> PageResponseBody<T> of(Slice<S> slice, Function<S, T> mapper) {
        return new PageResponseBody<>(slice.items().stream().map(mapper).toList(),
                slice.page(), slice.size(), slice.hasMore());
    }
}
