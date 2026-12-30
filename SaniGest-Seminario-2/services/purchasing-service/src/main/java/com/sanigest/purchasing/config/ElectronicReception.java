package com.sanigest.purchasing.config;

import com.sanigest.purchasing.client.ReceivedInvoiceProvider;

/** Provider that receives electronic invoices; {@code null} if there is none. */
public record ElectronicReception(ReceivedInvoiceProvider provider) {

    public boolean available() {
        return provider != null;
    }

    public boolean simulated() {
        return provider != null && provider.simulated();
    }
}
