package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the company authorization: a single text per situation, for whoever raises or maps them. */
public final class CompanyAuthorizationErrors {

    /** Single message for any denial: it does not reveal whether the company or the membership exist. */
    public static final String ACCESS_DENIED = "No permission for this operation in the company";
    /** It is only shown to a member whose role does have the permission: it reveals nothing to third parties. */
    public static final String READ_ONLY = "The company is read-only";

    private CompanyAuthorizationErrors() {}

    /** The same generic denial for any use case that evaluates memberships directly. */
    public static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, ACCESS_DENIED);
    }
}
