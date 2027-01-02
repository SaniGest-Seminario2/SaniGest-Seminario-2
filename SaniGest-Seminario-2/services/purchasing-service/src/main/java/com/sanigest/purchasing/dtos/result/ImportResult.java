package com.sanigest.purchasing.dtos.result;

import java.util.List;

/**
 * @param newCount rows recorded; if it was only checking, the ones that would be recorded
 * @param existing position (0-based) of the rows skipped because they already existed
 */
public record ImportResult(int newCount, List<Integer> existing) {}
