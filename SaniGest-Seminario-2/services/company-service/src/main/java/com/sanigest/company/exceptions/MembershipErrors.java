package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the membership: a single text per situation, for whoever raises or maps them. */
public final class MembershipErrors {

    public static final String MEMBER_NOT_FOUND = "Member not found";
    public static final String ALREADY_OWNER = "alreadyOwner";
    public static final String NEW_OWNER_NOT_ACTIVE = "newOwnerNotActive";

    private MembershipErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, MEMBER_NOT_FOUND);
    }
}
