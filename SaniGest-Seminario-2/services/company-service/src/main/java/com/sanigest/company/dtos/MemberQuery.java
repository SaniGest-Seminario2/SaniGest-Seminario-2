package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

/**
 * Filters of the member list. Null {@code status} = ACTIVE and SUSPENDED; null {@code role} = all; null
 * {@code text} = no search (otherwise, first name, last name or email, which live in User Service).
 */
public record MemberQuery(PageQuery page, MembershipStatus status, CompanyRole role, String text) {

    public static final int MAX_TEXT_LENGTH = 100;

    public MemberQuery {
        text = text == null || text.isBlank() ? null : text.strip();
    }

    public MemberQuery(PageQuery page, MembershipStatus status, CompanyRole role) {
        this(page, status, role, null);
    }

    public boolean hasText() {
        return text != null;
    }
}
