package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.Movement;
import com.sanigest.contract.billing.v1.MovementAccount;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementSummary;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.dtos.MovementBody;
import com.sanigest.gateway.dtos.MovementDetailBody;
import com.sanigest.gateway.dtos.MovementPageBody;
import com.sanigest.gateway.dtos.MovementSummaryBody;

import io.grpc.Status;

import java.time.Instant;
import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de ingresos y egresos. En REST los enums van sin prefijo ({@code INCOME}); en el contrato, con
 * él. Un valor desconocido en la respuesta indica contratos desalineados (INTERNAL). Los campos vacíos van {@code null}.
 */
public final class MovementRestMapper {

    public static final String TYPES = "INCOME, EXPENSE, INTERNAL_TRANSFER";
    public static final String ORIGINS = "COLLECTION, SUPPLIER_PAYMENT, MANUAL";
    public static final String ACCOUNTS = "GENERAL_CASH, PETTY_CASH, BANCO_POPULAR, BANRESERVAS, CARDS_RECEIVABLE";

    private static final String TYPE = "MOVEMENT_TYPE_";
    private static final String ORIGIN = "MOVEMENT_ORIGIN_";
    private static final String ACCOUNT = "MOVEMENT_ACCOUNT_";
    private static final String METHOD = "PAYMENT_METHOD_";

    private MovementRestMapper() {}

    public static MovementType parseType(String value) {
        return parse(value, TYPE, MovementType.class, MovementType.MOVEMENT_TYPE_UNSPECIFIED);
    }

    public static MovementOrigin parseOrigin(String value) {
        return parse(value, ORIGIN, MovementOrigin.class, MovementOrigin.MOVEMENT_ORIGIN_UNSPECIFIED);
    }

    public static MovementAccount parseAccount(String value) {
        return parse(value, ACCOUNT, MovementAccount.class, MovementAccount.MOVEMENT_ACCOUNT_UNSPECIFIED);
    }

    public static MovementPageBody movements(ListMovementsResponse r) {
        var page = r.getPage();
        return new MovementPageBody(r.getMovementsList().stream().map(MovementRestMapper::row).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(), summary(r.getSummary()));
    }

    public static MovementDetailBody detail(MovementDetailResponse r) {
        var m = row(r.getMovement());
        return new MovementDetailBody(m.id(), m.number(), m.date(), m.concept(), m.category(), m.type(), m.origin(),
            m.method(), m.amount(), account(r.getAccount()), account(r.getDestinationAccount()),
            emptyToNull(r.getParty()), emptyToNull(r.getReference()), emptyToNull(r.getNotes()),
            emptyToNull(r.getSourceId()), r.getCreatedBy(), r.hasCreatedAt() ? instant(r.getCreatedAt()) : null);
    }

    private static MovementBody row(Movement m) {
        return new MovementBody(m.getId(), m.getNumber(), m.getDate(), m.getConcept(), emptyToNull(m.getCategory()),
            domainName(m.getType(), TYPE), domainName(m.getOrigin(), ORIGIN),
            m.getMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null : domainName(m.getMethod(), METHOD),
            m.getAmount());
    }

    private static MovementSummaryBody summary(MovementSummary s) {
        return new MovementSummaryBody(s.getIncome(), s.getExpense(), s.getNet(), null, null,
            s.getByDayList().stream()
                .map(d -> new MovementSummaryBody.DayFlow(d.getDay(), d.getIncome(), d.getExpense())).toList(),
            s.getExpensesByCategoryList().stream()
                .map(c -> new MovementSummaryBody.CategoryTotal(c.getCategory(), c.getTotal())).toList(),
            s.getCategoriesList().stream().toList());
    }

    private static String account(MovementAccount value) {
        return value == MovementAccount.MOVEMENT_ACCOUNT_UNSPECIFIED ? null : domainName(value, ACCOUNT);
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) return null;
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Billing Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }
}
