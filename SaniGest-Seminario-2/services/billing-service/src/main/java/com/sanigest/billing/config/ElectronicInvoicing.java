package com.sanigest.billing.config;

import com.sanigest.billing.client.ElectronicInvoiceProvider;

/** The service's electronic invoicing provider, if there is one. */
public class ElectronicInvoicing {

    private final ElectronicInvoiceProvider provider;

    public ElectronicInvoicing(ElectronicInvoiceProvider provider) {
        this.provider = provider;
    }

    public boolean available() {
        return provider != null;
    }

    public boolean simulated() {
        return provider != null && provider.simulated();
    }

    public ElectronicInvoiceProvider provider() {
        if (provider == null) {
            throw new IllegalStateException("No hay proveedor de facturación electrónica configurado");
        }
        return provider;
    }
}
