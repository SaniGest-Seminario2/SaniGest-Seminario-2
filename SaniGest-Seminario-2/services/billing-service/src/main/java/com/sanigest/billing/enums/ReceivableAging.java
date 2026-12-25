package com.sanigest.billing.enums;

/**
 * Tramos de antigüedad por días de atraso (hoy − vencimiento), solo para cuentas con saldo. {@code CURRENT}: vence hoy
 * o después. Los límites son inclusivos: 30 días es {@code D1_30}; 31, {@code D31_60}; 90, {@code D61_90}.
 */
public enum ReceivableAging {
    CURRENT(Integer.MIN_VALUE, 0), D1_30(1, 30), D31_60(31, 60), D61_90(61, 90), D90_PLUS(91, Integer.MAX_VALUE);

    private final int minDays;
    private final int maxDays;

    ReceivableAging(int minDays, int maxDays) {
        this.minDays = minDays;
        this.maxDays = maxDays;
    }

    /** Menor número de días de atraso del tramo ({@code CURRENT}: sin límite). */
    public int minDays() { return minDays; }

    /** Mayor número de días de atraso del tramo ({@code D90_PLUS}: sin límite). */
    public int maxDays() { return maxDays; }

    public static ReceivableAging of(long daysOverdue) {
        for (var aging : values()) {
            if (daysOverdue >= aging.minDays && daysOverdue <= aging.maxDays) return aging;
        }
        throw new IllegalArgumentException("days");
    }
}
