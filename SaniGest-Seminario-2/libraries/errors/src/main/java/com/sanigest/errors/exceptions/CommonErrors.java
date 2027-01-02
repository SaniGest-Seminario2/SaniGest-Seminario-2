package com.sanigest.errors.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.mappers.ErrorMapper;

/**
 * Errors shared by all the services, with a single text per situation. Centralizing them prevents two
 * services from answering differently to the same case (which would allow deducing in which service or step
 * the identity failed) and keeps the client-facing messages in one place.
 * <p>
 * A domain's own errors (e.g. an invitation's status) stay in its service.
 */
public final class CommonErrors {

    public static final String AUTHENTICATION_REQUIRED = "Authentication required";
    public static final String INVALID_IDENTITY = "Invalid identity";
    public static final String EMAIL_NOT_VERIFIED = "The email address is not verified";
    public static final String ACCOUNT_INACTIVE = "The account is not active";
    public static final String INVALID_COMPANY_ID = "invalidCompanyId";
    /** Same text that {@link ErrorMapper#toGrpc} uses to mask {@link ErrorCode#INTERNAL}. */
    public static final String INTERNAL_ERROR = "Internal server error";

    private CommonErrors() {}

    public static ServiceException authenticationRequired() {
        return new ServiceException(ErrorCode.UNAUTHENTICATED, AUTHENTICATION_REQUIRED);
    }

    public static ServiceException invalidIdentity() {
        return new ServiceException(ErrorCode.UNAUTHENTICATED, INVALID_IDENTITY);
    }

    public static ServiceException emailNotVerified() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, EMAIL_NOT_VERIFIED);
    }

    public static ServiceException accountInactive() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, ACCOUNT_INACTIVE);
    }

    public static ServiceException invalidCompanyId() {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_COMPANY_ID);
    }

    public static ServiceException internal() {
        return new ServiceException(ErrorCode.INTERNAL, INTERNAL_ERROR);
    }
}
