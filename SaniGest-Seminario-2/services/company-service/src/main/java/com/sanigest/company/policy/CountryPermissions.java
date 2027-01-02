package com.sanigest.company.policy;

import com.sanigest.company.enums.permission.CompanyPermission;

/** Permissions that depend on the company's country as well as the role. Everything else is in every country. */
public final class CountryPermissions {

    private static final String DOMINICAN_REPUBLIC = "DO";

    private CountryPermissions() {}

    /** @param country ISO 3166-1 alpha-2 */
    public static boolean includes(String country, CompanyPermission permission) {
        return permission != CompanyPermission.DGII_MODULES || DOMINICAN_REPUBLIC.equals(country);
    }
}
