package com.sanigest.company.dtos;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/** Page of results independent of Spring Data for the gRPC contract. */
public record PageResult<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <E, T> PageResult<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResult<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages());
    }
}
