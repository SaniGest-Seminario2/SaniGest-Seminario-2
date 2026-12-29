package com.sanigest.billing.mappers;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * CSV de ingresos y egresos con el formato común de la aplicación ({@code shared/lib/csv.ts} del frontend): separador
 * {@code ;}, BOM UTF-8 para Excel, CRLF, todo entre comillas y fórmulas neutralizadas. Los textos son los de la pantalla.
 * El importe va sin signo: lo da la columna Tipo.
 */
public final class MovementCsv {

    static final List<String> HEADERS = List.of("Referencia", "Fecha", "Concepto", "Categoría", "Tipo", "Origen", "Medio",
        "Importe", "Cuenta", "Cuenta de destino", "Estado");
    private static final Map<MovementType, String> TYPES = Map.of(MovementType.INCOME, "Ingreso",
        MovementType.EXPENSE, "Egreso", MovementType.INTERNAL_TRANSFER, "Transferencia interna");
    private static final Map<MovementOrigin, String> ORIGINS = Map.of(MovementOrigin.COLLECTION, "Cobros de clientes",
        MovementOrigin.CASH_SALE, "Ventas de contado", MovementOrigin.SUPPLIER_PAYMENT, "Cuentas por pagar",
        MovementOrigin.CASH_PURCHASE, "Compras de contado",
        MovementOrigin.CREDIT_NOTE_REFUND, "Notas de crédito",
        MovementOrigin.SUPPLIER_NOTE, "Notas de proveedores", MovementOrigin.MANUAL, "Manual");
    private static final Map<PaymentMethod, String> METHODS = Map.of(PaymentMethod.CASH, "Efectivo",
        PaymentMethod.TRANSFER, "Transferencia bancaria", PaymentMethod.CARD, "Tarjeta", PaymentMethod.CHECK, "Cheque");

    private MovementCsv() {}

    public static byte[] of(List<Movement> movements) {
        return Stream.concat(Stream.of(HEADERS), movements.stream().map(MovementCsv::row))
            .map(fields -> fields.stream().map(MovementCsv::escape).collect(Collectors.joining(";")))
            .collect(Collectors.joining("\r\n", "\uFEFF", "")).getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> row(Movement m) {
        boolean transfer = m.getType() == MovementType.INTERNAL_TRANSFER;
        String method = m.getMethod() != null ? METHODS.get(m.getMethod()) : transfer ? "" : "No especificado";
        String account = m.getAccountName() != null ? m.getAccountName() : "No especificada";
        return List.of(m.getNumber(), m.getDate().toString(), m.getConcept(), text(m.getCategory()), TYPES.get(m.getType()),
            ORIGINS.get(m.getOrigin()), method, InvoiceGrpcMapper.money(m.getAmount()), account,
            text(m.getDestinationAccountName()), m.isVoided() ? "Anulado" : "Vigente");
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /** Un texto que empiece como una fórmula lleva {@code '} delante: Excel la ejecutaría. Ningún importe es negativo. */
    static String escape(String value) {
        boolean formula = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0;
        return '"' + (formula ? "'" : "") + value.replace("\"", "\"\"") + '"';
    }
}
