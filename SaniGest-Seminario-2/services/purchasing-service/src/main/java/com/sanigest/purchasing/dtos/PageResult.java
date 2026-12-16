package com.sanigest.purchasing.dtos;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/** Página ya resuelta (sin entidades JPA fuera de la transacción). {@code page} en base 0. */
public record PageResult<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public static <E, T> PageResult<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResult<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages());
    }
}
