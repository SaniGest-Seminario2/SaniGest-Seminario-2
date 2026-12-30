package com.sanigest.billing.client;

/** The electronic invoicing provider or the DGII did not answer. It says nothing about the invoice: it is retried. */
public class ElectronicProviderUnavailableException extends RuntimeException {

    public ElectronicProviderUnavailableException(String message) {
        super(message);
    }
}
