package com.sanigest.company.enums;

/**
 * Planes de SaniGest (docs/subscriptions.md). Los dos operan el negocio completo; Pro añade volumen, análisis (proyección
 * y alertas) y los correos a los clientes: facturas y recordatorios de cobro. Los límites son por empresa; los mensuales, por mes calendario.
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

    /** Enviar la factura por correo al emitirla. */
    public boolean includesInvoiceEmail() { return advanced; }

    /** Enviar por correo recordatorios de cobro a los clientes. */
    public boolean includesCollectionReminders() { return advanced; }

    /** Importar estados de cuenta y conciliarlos. */
    public boolean includesBankReconciliation() { return advanced; }

    /** Permisos que dependen del plan además del rol. Todo lo demás está en ambos planes. */
    public boolean includes(CompanyPermission permission) {
        return advanced || permission != CompanyPermission.INSIGHTS_READ;
    }
}
