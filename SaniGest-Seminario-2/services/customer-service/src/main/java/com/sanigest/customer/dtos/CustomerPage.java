package com.sanigest.customer.dtos;

import java.util.List;

/** Página ya resuelta (sin entidades JPA fuera de la transacción). {@code page} en base 0. */
public record CustomerPage<T>(List<T> items, int page, int size, long totalElements, int totalPages) {}
