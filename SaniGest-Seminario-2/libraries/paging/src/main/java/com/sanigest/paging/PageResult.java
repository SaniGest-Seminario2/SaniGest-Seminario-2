package com.sanigest.paging;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/** Page already resolved (no JPA entities outside the transaction). {@code page} is 0-based. */
public record PageResult<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <E, T> PageResult<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResult<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages());
    }
}
