package com.sanigest.user.enums;

/** Audited actions on a user's identity. Only codes: never field values. */
public enum IdentityAuditAction {
    USER_PROVISIONED,
    PROFILE_SYNCHRONIZED,
    EMAIL_CHANGED
}
