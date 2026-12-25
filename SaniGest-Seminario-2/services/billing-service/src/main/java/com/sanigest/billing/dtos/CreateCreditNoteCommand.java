package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Nota de crédito que se emite. Idempotente: la misma clave en la empresa es la misma nota.
 *
 * @param invoiceVersion la de la última ficha leída: si cambió, el saldo o lo ya acreditado pueden ser otros
 * @param restock        si los productos vuelven al inventario
 * @param refund         cómo se devuelve lo ya cobrado; {@link CashPayment#NONE} si solo baja el saldo
 */
public record CreateCreditNoteCommand(long companyId, UUID invoiceId, long invoiceVersion, String reason, boolean restock,
        List<Line> lines, CashPayment refund, UUID idempotencyKey) {

    /** @param invoiceLine posición de la línea en la factura, desde 0 */
    public record Line(int invoiceLine, BigDecimal quantity) {}

    public CreateCreditNoteCommand {
        lines = List.copyOf(lines);
    }

    /** Sin el motivo ni las cantidades. */
    @Override
    public String toString() {
        return "CreateCreditNoteCommand[companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
