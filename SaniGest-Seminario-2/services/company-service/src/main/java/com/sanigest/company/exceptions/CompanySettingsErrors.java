package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the company settings: a single text per situation, for whoever raises or maps them. */
public final class CompanySettingsErrors {

    public static final String VERSION_CONFLICT =
        "The settings were changed by another user";

    private CompanySettingsErrors() {}

    public static ServiceException conflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }
}
