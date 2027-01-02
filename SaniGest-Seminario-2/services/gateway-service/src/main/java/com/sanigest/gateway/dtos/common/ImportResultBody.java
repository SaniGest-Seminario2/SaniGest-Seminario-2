package com.sanigest.gateway.dtos.common;

import java.util.List;

/**
 * Result of importing a batch of customers, items or opening balances.
 *
 * @param newCount     rows recorded; with {@code validateOnly}, the ones that would be recorded
 * @param existingRows position (0-based) of the rows skipped because they already existed
 */
public record ImportResultBody(int newCount, List<Integer> existingRows) {}
