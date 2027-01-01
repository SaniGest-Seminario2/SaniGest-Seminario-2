package com.sanigest.company.dtos.query;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;

/**
 * Filters of the invitation list. Null {@code status}/{@code role} = all; null {@code email} = all (exact
 * match of the normalized email).
 */
public record InvitationQuery(PageQuery page, InvitationStatus status, CompanyRole role, String email, Sort sort) {

    public enum Sort { CREATED_AT_DESC, CREATED_AT_ASC, EXPIRES_AT_ASC, EXPIRES_AT_DESC }

    /** Without the filtered email. */
    @Override
    public String toString() {
        return "InvitationQuery[page=" + page + ", status=" + status + ", role=" + role + ", sort=" + sort + "]";
    }
}
