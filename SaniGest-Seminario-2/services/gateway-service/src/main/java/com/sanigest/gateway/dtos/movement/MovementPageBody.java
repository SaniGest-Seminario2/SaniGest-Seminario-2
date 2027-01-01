package com.sanigest.gateway.dtos.movement;

import java.util.List;

/** Page of income and expenses with the summary of the whole filter. */
public record MovementPageBody(List<MovementBody> items, int page, int size, long totalElements, int totalPages,
        MovementSummaryBody summary) {}
