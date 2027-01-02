package com.sanigest.customer.dtos.page;

import java.util.List;

/** Page already resolved (no JPA entities outside the transaction). {@code page} is 0-based. */
public record CustomerPage<T>(List<T> items, int page, int size, long totalElements, int totalPages) {}
