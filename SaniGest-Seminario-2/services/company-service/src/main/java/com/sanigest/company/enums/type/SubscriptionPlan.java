package com.sanigest.company.enums.type;

import com.sanigest.company.enums.permission.CompanyPermission;

/**
 * SaniGest plans. Both run the full business; Pro adds volume, analysis (forecast and alerts) and the emails to
 * customers: invoices and payment reminders. The limits are per company; the monthly ones, per calendar month.
 */
public enum SubscriptionPlan {
    BASIC(3, 300, 30, false),
    PRO(15, 2_000, 500, true);

    private final int maxUsers;
    private final int maxInvoicesPerMonth;
    private final int assistantQuestionsPerMonth;
    private final boolean advanced;

    SubscriptionPlan(int maxUsers, int maxInvoicesPerMonth, int assistantQuestionsPerMonth, boolean advanced) {
        this.maxUsers = maxUsers;
        this.maxInvoicesPerMonth = maxInvoicesPerMonth;
        this.assistantQuestionsPerMonth = assistantQuestionsPerMonth;
        this.advanced = advanced;
    }

    public int maxUsers() { return maxUsers; }
    public int maxInvoicesPerMonth() { return maxInvoicesPerMonth; }
    public int assistantQuestionsPerMonth() { return assistantQuestionsPerMonth; }

    /** Emailing the invoice when issuing it. */
    public boolean includesInvoiceEmail() { return advanced; }

    /** Emailing payment reminders to customers. */
    public boolean includesCollectionReminders() { return advanced; }

    /** Importing bank statements and reconciling them. */
    public boolean includesBankReconciliation() { return advanced; }

    /** Whether a company with this plan has what the other one includes. */
    public boolean includes(SubscriptionPlan other) {
        return compareTo(other) >= 0;
    }

    /** Permissions that depend on the plan as well as the role. Everything else is in both plans. */
    public boolean includes(CompanyPermission permission) {
        return advanced || permission != CompanyPermission.INSIGHTS_READ;
    }
}
