package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Línea ya interpretada. Un valor que no se pudo interpretar llega como {@code null} y su error ya está registrado. */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt
) {

    /**
     * Las mismas líneas con el precio de {@code prices}: no lo decide quien factura (para rebajar está el descuento). Un
     * producto que no esté conserva su línea (ya tiene su error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, BigDecimal> prices) {
        return lines.stream()
            .map(l -> prices.containsKey(l.productId())
                ? new InvoiceLineCommand(l.productId(), l.quantity(), prices.get(l.productId()), l.discountPercent(),
                    l.itbisRate(), l.itbisExempt())
                : l)
            .toList();
    }
}
