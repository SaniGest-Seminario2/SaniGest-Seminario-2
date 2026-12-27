package com.sanigest.company.enums;

/**
 * Acciones auditadas por Company Service. Se persisten como texto; nunca por ordinal. Un valor nuevo exige ampliar
 * el CHECK {@code ck_audit_events_action} de {@code db/audit-events.sql}.
 */
public enum AuditAction {
    COMPANY_CREATED,
    INVITATION_CREATED,
    INVITATION_RESENT,
    INVITATION_REVOKED,
    INVITATION_ACCEPTED,
    INVITATION_DECLINED,
    MEMBER_ROLE_CHANGED,
    MEMBER_SUSPENDED,
    MEMBER_REACTIVATED,
    MEMBER_REMOVED,
    MEMBER_REJOINED,
    OWNERSHIP_TRANSFERRED,
    COMPANY_SETTINGS_UPDATED,
    MONTH_CLOSED,
    MONTH_REOPENED,
    TAX_FILED,
    TAX_FILING_UNDONE,
    SUBSCRIPTION_ACTIVATED,
    SUBSCRIPTION_RENEWAL_CHANGED
}
