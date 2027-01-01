package com.sanigest.customer.enums.permission;

/**
 * Company Service permissions ({@code CompanyPermission}) that this service uses. The names must match
 * exactly: Company Service answers INVALID_ARGUMENT to an unknown name. The role → permission matrix lives there
 * (docs/company-rbac.md), never here.
 */
public enum CustomerPermission {
    CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE
}
