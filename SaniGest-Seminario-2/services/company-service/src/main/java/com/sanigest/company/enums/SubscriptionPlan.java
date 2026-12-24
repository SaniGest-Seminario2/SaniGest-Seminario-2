package com.sanigest.company.enums;

/** Planes de SaniGest y sus límites mensuales. Los límites todavía son informativos: no se aplican. */
public enum SubscriptionPlan {
    BASIC(3, 200, 20),
    PRO(15, 2_000, 500);

    private final int maxUsers;
    private final int maxInvoicesPerMonth;
    private final int assistantQuestionsPerMonth;

    SubscriptionPlan(int maxUsers, int maxInvoicesPerMonth, int assistantQuestionsPerMonth) {
        this.maxUsers = maxUsers;
        this.maxInvoicesPerMonth = maxInvoicesPerMonth;
        this.assistantQuestionsPerMonth = assistantQuestionsPerMonth;
    }

    public int maxUsers() { return maxUsers; }
    public int maxInvoicesPerMonth() { return maxInvoicesPerMonth; }
    public int assistantQuestionsPerMonth() { return assistantQuestionsPerMonth; }
}
