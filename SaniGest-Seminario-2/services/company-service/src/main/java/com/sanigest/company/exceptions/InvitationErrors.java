package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the invitation: a single text per situation, for whoever raises or maps them. */
public final class InvitationErrors {

    /** Single message for a nonexistent invitation, a wrong token or a different recipient. */
    public static final String INVALID_INVITATION = "The invitation is not valid or belongs to another account";
    public static final String ALREADY_MEMBER = "Already a member of this company";
    public static final String MEMBERSHIP_NOT_ACTIVE = "The membership in this company is not active";
    public static final String ALREADY_ACCEPTED = "The invitation was already accepted";
    public static final String CONCURRENT_CHANGE = "The invitation was changed by another operation";
    public static final String PENDING_EXISTS = "There is already a pending invitation for this email in the company";
    public static final String SELF_INVITATION = "selfInvitation";
    public static final String NOT_FOUND = "Invitation not found";
    public static final String COOLDOWN = "resendCooldown";
    public static final String MAX_RESENDS = "resendLimit";

    private InvitationErrors() {}

    public static ServiceException invalidInvitation() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, INVALID_INVITATION);
    }
}
