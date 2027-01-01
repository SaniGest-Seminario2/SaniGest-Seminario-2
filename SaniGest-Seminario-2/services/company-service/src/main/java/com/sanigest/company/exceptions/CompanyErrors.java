package com.sanigest.company.exceptions;

/** Errors of the company: a single text per situation, for whoever raises or maps them. */
public final class CompanyErrors {

    public static final String CONCURRENT_CHANGE = "The operation collided with another change";

    private CompanyErrors() {}
}
