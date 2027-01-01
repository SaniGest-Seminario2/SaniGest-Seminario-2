package com.sanigest.billing.messaging.outbox;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.event.SaleCreditedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** Kafka keeps the events 30 days: the ones published before a field was added are still read, and the field is unknown. */
class StoredEventCompatibilityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void aSaleFromBeforeTheAccountingFields() {
        var event = JSON.readValue("""
            {"eventId": "0d9c1f5e-3b1d-3c55-9a57-0f6e1c2b3a49", "eventType": "billing.sale.recorded", "eventVersion": 1,
             "occurredAt": "2026-12-20T14:30:00Z", "aggregateType": "SALES_INVOICE",
             "aggregateId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
             "data": {"saleId": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "companyId": 10, "number": "FAC-000001",
              "issueDate": "2026-12-20", "dueDate": null, "paymentCondition": "CASH", "receiptType": "CONSUMIDOR_FINAL",
              "customerId": "3f2504e0-4f89-41d3-9a0c-0305e82c3301", "createdBy": "16e6b328-d953-4ebc-a277-c301a0ac182d",
              "subtotal": "100.00", "discount": "0.00", "itbis": "18.00", "total": "118.00",
              "lines": [{"productId": "9b2d5c1a-6e3f-4a8b-9c0d-1e2f3a4b5c6d", "productName": "Papel", "itemType": "PRODUCT",
               "quantity": "1", "unitPrice": "100", "subtotal": "100.00", "discount": "0.00", "itbis": "18.00",
               "total": "118.00"}]}}""", SaleRecordedEvent.class);

        assertEquals("118.00", event.data().total());
        assertNull(event.data().paymentMethod());
        assertNull(event.data().accountId());
        assertNull(event.data().legalTip());
        assertNull(event.data().selectiveTax());
        assertNull(event.data().otherTaxes());
        assertNull(event.data().lines().getFirst().itbisRate());
        assertNull(event.data().lines().getFirst().itbisExempt());
    }

    @Test
    void aCreditNoteFromBeforeTheAccountingFields() {
        var event = JSON.readValue("""
            {"eventId": "0d9c1f5e-3b1d-3c55-9a57-0f6e1c2b3a49", "eventType": "billing.sale.credited", "eventVersion": 1,
             "occurredAt": "2026-12-22T14:30:00Z", "aggregateType": "SALES_INVOICE",
             "aggregateId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
             "data": {"creditNoteId": "9b2d5c1a-6e3f-4a8b-9c0d-1e2f3a4b5c6d", "saleId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
              "companyId": 10, "number": "NC-000001", "creditDate": "2026-12-22", "subtotal": "100.00", "discount": "0.00",
              "itbis": "18.00", "total": "118.00", "lines": [{"saleLine": 1, "quantity": "1", "subtotal": "100.00",
               "discount": "0.00", "itbis": "18.00", "total": "118.00"}]}}""", SaleCreditedEvent.class);

        assertEquals("118.00", event.data().total());
        assertNull(event.data().balanceReduced());
        assertNull(event.data().refunded());
        assertNull(event.data().restocked());
        assertNull(event.data().itbisExcluded());
        assertNull(event.data().lines().getFirst().itemType());
    }

    @Test
    void aSupplierPaymentFromBeforeTheWithholdings() {
        var event = JSON.readValue("""
            {"eventId": "0d9c1f5e-3b1d-3c55-9a57-0f6e1c2b3a49", "eventType": "purchasing.supplier-payment.registered",
             "eventVersion": 1, "occurredAt": "2026-12-23T10:00:00Z", "aggregateType": "SUPPLIER_PAYMENT",
             "aggregateId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
             "data": {"paymentId": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "companyId": 10, "number": "PAG-000001",
              "purchaseId": "9b2d5c1a-6e3f-4a8b-9c0d-1e2f3a4b5c6d", "purchaseNumber": "CMP-000001",
              "purchaseType": "EXPENSE", "concept": "Luz", "expenseCategory": "ELECTRICITY", "assetCategory": null,
              "supplierName": "Edesur", "paymentDate": "2026-12-23", "method": "CASH", "amount": "850.00",
              "reference": null, "notes": null, "createdByName": "Ana", "createdAt": "2026-12-23T10:00:00Z",
              "accountId": null, "noteKind": null}}""", SupplierPaymentRegisteredEvent.class);

        assertEquals("850.00", event.data().amount());
        assertNull(event.data().isrWithheld());
        assertNull(event.data().itbisWithheld());
        assertNull(event.data().gross());
    }
}
