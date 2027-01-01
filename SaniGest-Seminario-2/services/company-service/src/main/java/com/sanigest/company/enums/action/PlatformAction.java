package com.sanigest.company.enums.action;

/** What a SaniGest owner did in the platform panel. A new one requires a migration ({@code ck_platform_accesses_action}). */
public enum PlatformAction {
    SUMMARY_VIEWED,
    COMPANIES_VIEWED,
    /** Opened a company's record: it always carries company and reason. */
    COMPANY_OPENED,
    PAYMENTS_VIEWED,
    ACCESSES_VIEWED,
    /** Granted or removed the Pro plan at no cost: they carry company and reason. */
    COMPLIMENTARY_GRANTED,
    COMPLIMENTARY_REVOKED,
    /** Changes to a company: they carry company and reason. */
    TRIAL_EXTENDED,
    COMPANY_SUSPENDED,
    COMPANY_REACTIVATED
}
