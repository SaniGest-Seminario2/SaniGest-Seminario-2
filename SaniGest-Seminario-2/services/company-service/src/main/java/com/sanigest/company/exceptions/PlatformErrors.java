package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the platform: a single text per situation, for whoever raises or maps them. */
public final class PlatformErrors {

    public static final String REASON_LENGTH = "reason: platformReason(min=5|max=200)";
    public static final String NOT_EXTENDABLE = "Only the trial of a company without a paid plan, without free Pro and not suspended can be extended";

    private PlatformErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, "Company not found");
    }
}
