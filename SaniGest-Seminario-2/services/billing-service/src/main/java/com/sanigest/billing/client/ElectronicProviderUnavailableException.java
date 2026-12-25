package com.sanigest.billing.client;

/** El proveedor de facturación electrónica o la DGII no respondieron. No dice nada de la factura: se reintenta. */
public class ElectronicProviderUnavailableException extends RuntimeException {

    public ElectronicProviderUnavailableException(String message) {
        super(message);
    }
}
