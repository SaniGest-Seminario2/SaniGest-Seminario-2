package com.sanigest.purchasing.config;

import com.sanigest.purchasing.client.ReceivedInvoiceProvider;

/** Proveedor de recepción de facturas electrónicas; {@code null} si no hay ninguno. */
public record ElectronicReception(ReceivedInvoiceProvider provider) {

    public boolean available() {
        return provider != null;
    }

    public boolean simulated() {
        return provider != null && provider.simulated();
    }
}
