package com.sanigest.purchasing.exceptions;

/** Errors of the withholding: a single text per situation, for whoever raises or maps them. */
public final class WithholdingErrors {

    public static final String OVER_SERVICES = "withholdingServicesLeft(amount=%s)";
    public static final String OVER_ITBIS = "withholdingItbisLeft(amount=%s)";
    public static final String ONE_ISR_CONCEPT = "withholdingOneConcept";
    public static final String ELECTRONIC = "withholdingElectronic";
    public static final String NO_RATE = "withholdingNoRate";

    private WithholdingErrors() {}
}
