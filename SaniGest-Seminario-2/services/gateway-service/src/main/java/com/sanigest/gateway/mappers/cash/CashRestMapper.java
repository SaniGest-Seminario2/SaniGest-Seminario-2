package com.sanigest.gateway.mappers.cash;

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
import com.sanigest.gateway.dtos.cash.CashCollectionBody;
import com.sanigest.gateway.dtos.cash.CashSessionBody;
import com.sanigest.gateway.dtos.cash.CashSessionDetailBody;
import com.sanigest.gateway.dtos.cash.CashSessionTotalsBody;
import com.sanigest.gateway.dtos.cash.CashTenderBody;
import com.sanigest.gateway.dtos.cash.RegisteredCollectionBody;
import com.sanigest.gateway.dtos.common.PageBody;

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
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public static CashSessionBody toSession(CashSessionResponse response) {
        return toSession(response.getSession());
    }

    public static CashSessionBody toSession(CashSession cashSession) {
        return new CashSessionBody(cashSession.getId(), cashSession.getNumber(), cashSession.getCashierId(),
            cashSession.getOpenedBy(), toInstant(cashSession.getOpenedAt()),
            cashSession.hasExpiresAt() ? toInstant(cashSession.getExpiresAt()) : null, cashSession.getExpired(),
            cashSession.getOpeningFloat(), domainName(cashSession.getStatus(), STATUS), cashSession.getVersion(),
            toTotals(cashSession.getTotals()),
            emptyToNull(cashSession.getCountedCash()), emptyToNull(cashSession.getDifference()),
            cashSession.hasClosedAt() ? toInstant(cashSession.getClosedAt()) : null,
            emptyToNull(cashSession.getClosedBy()), emptyToNull(cashSession.getNotes()));
    }

    public static CashSessionDetailBody toDetail(CashSessionDetailResponse response) {
        var cashSession = response.getSession();
        return new CashSessionDetailBody(cashSession.getId(), cashSession.getNumber(), cashSession.getCashierId(),
            cashSession.getOpenedBy(),
            toInstant(cashSession.getOpenedAt()),
            cashSession.hasExpiresAt() ? toInstant(cashSession.getExpiresAt()) : null, cashSession.getExpired(),
            cashSession.getOpeningFloat(), domainName(cashSession.getStatus(), STATUS), cashSession.getVersion(),
            toTotals(cashSession.getTotals()), emptyToNull(cashSession.getCountedCash()),
            emptyToNull(cashSession.getDifference()),
            cashSession.hasClosedAt() ? toInstant(cashSession.getClosedAt()) : null,
            emptyToNull(cashSession.getClosedBy()), emptyToNull(cashSession.getNotes()),
            response.getCollectionsList().stream().map(CashRestMapper::toCollection).toList(),
            response.getSalesList().stream().map(CashRestMapper::toDocument).toList(),
            response.getRefundsList().stream().map(CashRestMapper::toDocument).toList());
    }

    public static PageBody<CashSessionBody> toSessions(ListSessionsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getSessionsList().stream().map(CashRestMapper::toSession).toList(),
            page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static RegisteredCollectionBody toRegistered(RegisterCollectionResponse response) {
        return new RegisteredCollectionBody(toCollection(response.getCollection()),
            new RegisteredCollectionBody.Invoice(response.getBalance(),
                domainName(response.getPaymentStatus(), PAYMENT_STATUS),
                response.getInvoiceVersion()),
            new RegisteredCollectionBody.Session(toTotals(response.getTotals()), response.getSessionVersion()));
    }

    private static CashSessionTotalsBody toTotals(CashSessionTotals cashSessionTotals) {
        return new CashSessionTotalsBody(cashSessionTotals.getCollected(), cashSessionTotals.getCash(),
            cashSessionTotals.getCashChange(), cashSessionTotals.getNetCash(),
            cashSessionTotals.getOtherMethods(), cashSessionTotals.getExpectedCash(), cashSessionTotals.getCount(),
            cashSessionTotals.getCashSales(), cashSessionTotals.getCashRefunds());
    }

    private static CashSessionDetailBody.Document toDocument(CashDocument cashDocument) {
        return new CashSessionDetailBody.Document(cashDocument.getInvoiceId(), cashDocument.getNumber(),
            cashDocument.getCustomerName(), cashDocument.getAmount());
    }

    private static CashCollectionBody toCollection(CashCollection cashCollection) {
        return new CashCollectionBody(cashCollection.getId(), cashCollection.getNumber(), cashCollection.getInvoiceId(),
            cashCollection.getInvoiceNumber(),
            cashCollection.getCustomerName(), cashCollection.getReceived(), cashCollection.getApplied(),
            cashCollection.getChange(),
            cashCollection.getTendersList().stream().map(CashRestMapper::toTender).toList(),
            emptyToNull(cashCollection.getNotes()),
            cashCollection.hasCreatedAt() ? toInstant(cashCollection.getCreatedAt()) : null);
    }

    private static CashTenderBody toTender(CashTender cashTender) {
        return new CashTenderBody(domainName(cashTender.getMethod(), METHOD), cashTender.getAmount(),
            emptyToNull(cashTender.getReference()),
            emptyToNull(cashTender.getPaymentId()));
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }
}
