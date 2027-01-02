package com.sanigest.purchasing.client.provider;

/** Provider that receives electronic invoices; {@code null} if there is none. */
public record ElectronicReception(ReceivedInvoiceProvider provider) {

    public boolean available() {
        return provider != null;
    }

    public boolean simulated() {
        return provider != null && provider.simulated();
    }
}
