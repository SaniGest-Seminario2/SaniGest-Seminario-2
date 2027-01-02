package com.sanigest.company.enums.permission;

public enum CompanyRole {
    OWNER,
    ADMIN,
    BILLER,
    CASHIER,
    /** Counter salesperson: sells for cash and operates their own cash register shift. */
    SELLER,
    PURCHASING_MANAGER,
    ACCOUNTANT,
    VIEWER
}