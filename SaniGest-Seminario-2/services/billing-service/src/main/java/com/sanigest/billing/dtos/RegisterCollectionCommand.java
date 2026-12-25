package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentMethod;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Cobro en caja ya validado en su forma ({@code CashPolicy}). Saldo, excedente frente al efectivo y versiones los
 * comprueba el servicio con el turno y la factura bloqueados.
 */
public record RegisterCollectionCommand(long companyId, UUID sessionId, UUID invoiceId, long invoiceVersion,
        List<Tender> tenders, String notes, long sessionVersion, UUID idempotencyKey) {

    public record Tender(PaymentMethod method, UUID accountId, BigDecimal amount, String reference) {}

    /** Sin importes, referencias ni notas. */
    @Override
    public String toString() {
        return "RegisterCollectionCommand[companyId=" + companyId + ", sessionId=" + sessionId + ", invoiceId="
            + invoiceId + "]";
    }
}
