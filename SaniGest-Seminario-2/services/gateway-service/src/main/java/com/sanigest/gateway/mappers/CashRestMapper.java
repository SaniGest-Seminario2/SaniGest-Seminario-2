package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CashCollection;
import com.sanigest.contract.billing.v1.CashDocument;
import com.sanigest.contract.billing.v1.CashSession;
import com.sanigest.contract.billing.v1.CashSessionDetailResponse;
import com.sanigest.contract.billing.v1.CashSessionResponse;
import com.sanigest.contract.billing.v1.CashSessionStatus;
import com.sanigest.contract.billing.v1.CashSessionTotals;
import com.sanigest.contract.billing.v1.CashTender;
import com.sanigest.contract.billing.v1.ListSessionsResponse;
import com.sanigest.contract.billing.v1.RegisterCollectionResponse;
import com.sanigest.gateway.dtos.CashCollectionBody;
import com.sanigest.gateway.dtos.CashSessionBody;
import com.sanigest.gateway.dtos.CashSessionDetailBody;
import com.sanigest.gateway.dtos.CashSessionTotalsBody;
import com.sanigest.gateway.dtos.CashTenderBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.RegisteredCollectionBody;

import io.grpc.Status;

import java.time.Instant;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of the cash register. In REST enums have no prefix ({@code OPEN}); in the contract, they do.
 * An unknown value in the response means misaligned contracts (INTERNAL). The contract's empty fields go as
 * {@code null}.
 */
public final class CashRestMapper {

    public static final String STATUSES = "OPEN, CLOSED";
    private static final String STATUS = "CASH_SESSION_STATUS_";
    private static final String METHOD = "PAYMENT_METHOD_";
    private static final String PAYMENT_STATUS = "INVOICE_PAYMENT_STATUS_";

    private CashRestMapper() {}

    public static CashSessionStatus parseStatus(String value) {
        if (value == null || !value.equals(value.toUpperCase(Locale.ROOT))) return null;
        try {
            var parsed = CashSessionStatus.valueOf(STATUS + value);
            return parsed == CashSessionStatus.CASH_SESSION_STATUS_UNSPECIFIED ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static CashSessionBody session(CashSessionResponse r) {
        return session(r.getSession());
    }

    public static CashSessionBody session(CashSession s) {
        return new CashSessionBody(s.getId(), s.getNumber(), s.getCashierId(), s.getOpenedBy(), instant(s.getOpenedAt()),
            s.hasExpiresAt() ? instant(s.getExpiresAt()) : null, s.getExpired(), s.getOpeningFloat(), domainName(s.getStatus(), STATUS), s.getVersion(), totals(s.getTotals()),
            emptyToNull(s.getCountedCash()), emptyToNull(s.getDifference()),
            s.hasClosedAt() ? instant(s.getClosedAt()) : null, emptyToNull(s.getClosedBy()), emptyToNull(s.getNotes()));
    }

    public static CashSessionDetailBody detail(CashSessionDetailResponse r) {
        var s = r.getSession();
        return new CashSessionDetailBody(s.getId(), s.getNumber(), s.getCashierId(), s.getOpenedBy(),
            instant(s.getOpenedAt()), s.hasExpiresAt() ? instant(s.getExpiresAt()) : null, s.getExpired(),
            s.getOpeningFloat(), domainName(s.getStatus(), STATUS), s.getVersion(),
            totals(s.getTotals()), emptyToNull(s.getCountedCash()), emptyToNull(s.getDifference()),
            s.hasClosedAt() ? instant(s.getClosedAt()) : null, emptyToNull(s.getClosedBy()), emptyToNull(s.getNotes()),
            r.getCollectionsList().stream().map(CashRestMapper::collection).toList(),
            r.getSalesList().stream().map(CashRestMapper::document).toList(),
            r.getRefundsList().stream().map(CashRestMapper::document).toList());
    }

    public static PageBody<CashSessionBody> sessions(ListSessionsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getSessionsList().stream().map(CashRestMapper::session).toList(), page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static RegisteredCollectionBody registered(RegisterCollectionResponse r) {
        return new RegisteredCollectionBody(collection(r.getCollection()),
            new RegisteredCollectionBody.Invoice(r.getBalance(), domainName(r.getPaymentStatus(), PAYMENT_STATUS),
                r.getInvoiceVersion()),
            new RegisteredCollectionBody.Session(totals(r.getTotals()), r.getSessionVersion()));
    }

    private static CashSessionTotalsBody totals(CashSessionTotals t) {
        return new CashSessionTotalsBody(t.getCollected(), t.getCash(), t.getCashChange(), t.getNetCash(),
            t.getOtherMethods(), t.getExpectedCash(), t.getCount(), t.getCashSales(), t.getCashRefunds());
    }

    private static CashSessionDetailBody.Document document(CashDocument d) {
        return new CashSessionDetailBody.Document(d.getInvoiceId(), d.getNumber(), d.getCustomerName(), d.getAmount());
    }

    private static CashCollectionBody collection(CashCollection c) {
        return new CashCollectionBody(c.getId(), c.getNumber(), c.getInvoiceId(), c.getInvoiceNumber(),
            c.getCustomerName(), c.getReceived(), c.getApplied(), c.getChange(),
            c.getTendersList().stream().map(CashRestMapper::tender).toList(), emptyToNull(c.getNotes()),
            c.hasCreatedAt() ? instant(c.getCreatedAt()) : null);
    }

    private static CashTenderBody tender(CashTender t) {
        return new CashTenderBody(domainName(t.getMethod(), METHOD), t.getAmount(), emptyToNull(t.getReference()),
            emptyToNull(t.getPaymentId()));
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
