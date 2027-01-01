package com.sanigest.billing.enums.filter;

/**
 * Aging buckets by days overdue (today − due date), only for receivables with a balance. {@code CURRENT}: due today or
 * later. The limits are inclusive: 30 days is {@code D1_30}; 31, {@code D31_60}; 90, {@code D61_90}.
 */
public enum ReceivableAging {
    CURRENT(Integer.MIN_VALUE, 0), D1_30(1, 30), D31_60(31, 60), D61_90(61, 90), D90_PLUS(91, Integer.MAX_VALUE);

    private final int minDays;
    private final int maxDays;

    ReceivableAging(int minDays, int maxDays) {
        this.minDays = minDays;
        this.maxDays = maxDays;
    }

    /** Lowest number of days overdue in the bucket ({@code CURRENT}: no limit). */
    public int minDays() { return minDays; }

    /** Highest number of days overdue in the bucket ({@code D90_PLUS}: no limit). */
    public int maxDays() { return maxDays; }

    public static ReceivableAging of(long daysOverdue) {
        for (var aging : values()) {
            if (daysOverdue >= aging.minDays && daysOverdue <= aging.maxDays) return aging;
        }
        throw new IllegalArgumentException("days");
    }
}
