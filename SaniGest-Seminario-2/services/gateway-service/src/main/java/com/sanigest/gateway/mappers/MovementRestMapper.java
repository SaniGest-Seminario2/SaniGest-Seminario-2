package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.AccountBalance;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccount;
import com.sanigest.contract.billing.v1.MoneyAccountRef;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.contract.billing.v1.Movement;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementSummary;
import com.sanigest.contract.billing.v1.MovementSupport;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.dtos.AccountBalanceBody;
import com.sanigest.gateway.dtos.MoneyAccountBody;
import com.sanigest.gateway.dtos.MovementBody;
import com.sanigest.gateway.dtos.MovementDetailBody;
import com.sanigest.gateway.dtos.MovementPageBody;
import com.sanigest.gateway.dtos.MovementSummaryBody;

import io.grpc.Status;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * REST ↔ gRPC translation of income and expenses. In REST enums have no prefix ({@code INCOME}); in the contract, they
 * do. An unknown value in the response means misaligned contracts (INTERNAL). Empty fields go as {@code null}.
 */
public final class MovementRestMapper {

    public static final String TYPES = "INCOME, EXPENSE, INTERNAL_TRANSFER";
    public static final String ORIGINS = "COLLECTION, SUPPLIER_PAYMENT, MANUAL, CASH_SALE, CASH_PURCHASE, "
        + "CREDIT_NOTE_REFUND, SUPPLIER_NOTE";
    public static final String CATEGORIES = Arrays.stream(MovementCategory.values())
        .filter(c -> c != MovementCategory.UNRECOGNIZED && c != MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED)
        .map(MovementRestMapper::categoryName).collect(Collectors.joining(", "));
    public static final String ACCOUNT_TYPES = "CASH, BANK, CARD";

    private static final String TYPE = "MOVEMENT_TYPE_";
    private static final String ORIGIN = "MOVEMENT_ORIGIN_";
    private static final String ACCOUNT = "MONEY_ACCOUNT_TYPE_";
    private static final String METHOD = "PAYMENT_METHOD_";

    private MovementRestMapper() {}

    public static MovementType parseType(String value) {
        return parse(value, TYPE, MovementType.class, MovementType.MOVEMENT_TYPE_UNSPECIFIED);
    }

    public static MovementOrigin parseOrigin(String value) {
        return parse(value, ORIGIN, MovementOrigin.class, MovementOrigin.MOVEMENT_ORIGIN_UNSPECIFIED);
    }

    public static MovementCategory parseCategory(String value) {
        return parse(value, "MOVEMENT_CATEGORY_", MovementCategory.class, MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED);
    }

    static String categoryName(MovementCategory category) {
        return domainName(category, "MOVEMENT_CATEGORY_");
    }

    /** {@code null} if a person wrote the concept. */
    static String conceptName(MovementConcept concept) {
        return concept == MovementConcept.MOVEMENT_CONCEPT_UNSPECIFIED ? null : domainName(concept, "MOVEMENT_CONCEPT_");
    }

    static String originName(MovementOrigin origin) {
        return domainName(origin, ORIGIN);
    }

    public static MoneyAccountType parseAccountType(String value) {
        return parse(value, ACCOUNT, MoneyAccountType.class, MoneyAccountType.MONEY_ACCOUNT_TYPE_UNSPECIFIED);
    }

    public static List<MoneyAccountBody> accounts(ListMoneyAccountsResponse r) {
        return r.getAccountsList().stream().map(MovementRestMapper::account).toList();
    }

    public static MoneyAccountBody account(MoneyAccount a) {
        return new MoneyAccountBody(a.getId(), a.getName(), domainName(a.getType(), ACCOUNT), a.getActive());
    }

    public static List<AccountBalanceBody> balances(ListAccountBalancesResponse r) {
        return r.getBalancesList().stream().map(MovementRestMapper::balance).toList();
    }

    public static AccountBalanceBody balance(AccountBalance b) {
        var a = b.getAccount();
        return new AccountBalanceBody(a.getId(), a.getName(), domainName(a.getType(), ACCOUNT), a.getActive(),
            emptyToNull(b.getStartingBalance()), emptyToNull(b.getStartingDate()),
            emptyToNull(b.getOpeningBalance()), emptyToNull(b.getClosingBalance()));
    }

    public static MovementPageBody movements(ListMovementsResponse r) {
        var page = r.getPage();
        return new MovementPageBody(r.getMovementsList().stream().map(MovementRestMapper::row).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(), summary(r.getSummary()));
    }

    public static MovementDetailBody detail(MovementDetailResponse r) {
        var m = row(r.getMovement());
        return new MovementDetailBody(m.id(), m.number(), m.date(), m.concept(), m.conceptCode(), m.sourceNumber(),
            m.category(), m.type(), m.origin(),
            m.method(), m.amount(), m.voided(), r.hasAccount() ? ref(r.getAccount()) : null,
            r.hasDestinationAccount() ? ref(r.getDestinationAccount()) : null,
            emptyToNull(r.getParty()), emptyToNull(r.getReference()), emptyToNull(r.getNotes()),
            emptyToNull(r.getSourceId()), emptyToNull(r.getCreatedBy()), r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            emptyToNull(r.getVoidReason()), emptyToNull(r.getVoidedBy()), r.hasVoidedAt() ? instant(r.getVoidedAt()) : null,
            r.hasSupport() ? support(r.getSupport()) : null);
    }

    private static MovementBody row(Movement m) {
        return new MovementBody(m.getId(), m.getNumber(), m.getDate(), emptyToNull(m.getConcept()),
            conceptName(m.getConceptCode()), emptyToNull(m.getSourceNumber()),
            m.getCategory() == MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED ? null : categoryName(m.getCategory()),
            domainName(m.getType(), TYPE), domainName(m.getOrigin(), ORIGIN),
            m.getMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null : domainName(m.getMethod(), METHOD),
            m.getAmount(), m.getVoided());
    }

    private static MovementDetailBody.Support support(MovementSupport s) {
        return new MovementDetailBody.Support(s.getFileName(), s.getContentType(), s.getSize(), s.getUploadedBy(),
            instant(s.getUploadedAt()));
    }

    private static MovementSummaryBody summary(MovementSummary s) {
        return new MovementSummaryBody(s.getIncome(), s.getExpense(), s.getNet(),
            emptyToNull(s.getOpeningBalance()), emptyToNull(s.getClosingBalance()),
            s.getByDayList().stream()
                .map(d -> new MovementSummaryBody.DayFlow(d.getDay(), d.getIncome(), d.getExpense())).toList(),
            s.getExpensesByCategoryList().stream()
                .map(c -> new MovementSummaryBody.CategoryTotal(categoryName(c.getCategory()), c.getTotal())).toList(),
            s.getCategoriesList().stream().map(MovementRestMapper::categoryName).toList());
    }

    private static MoneyAccountBody.Ref ref(MoneyAccountRef account) {
        return new MoneyAccountBody.Ref(account.getId(), account.getName());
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
            throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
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
