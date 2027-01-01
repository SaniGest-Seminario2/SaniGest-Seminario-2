package com.sanigest.gateway.mappers.movement;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.AccountBalance;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccount;
import com.sanigest.contract.billing.v1.MoneyAccountName;
import com.sanigest.contract.billing.v1.MoneyAccountRef;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.contract.billing.v1.Movement;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementSummary;
import com.sanigest.contract.billing.v1.MovementSupport;
import com.sanigest.contract.billing.v1.MovementTaxType;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.dtos.movement.AccountBalanceBody;
import com.sanigest.gateway.dtos.movement.MoneyAccountBody;
import com.sanigest.gateway.dtos.movement.MovementBody;
import com.sanigest.gateway.dtos.movement.MovementDetailBody;
import com.sanigest.gateway.dtos.movement.MovementPageBody;
import com.sanigest.gateway.dtos.movement.MovementSummaryBody;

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
        .filter(movementCategory -> movementCategory != MovementCategory.UNRECOGNIZED
            && movementCategory != MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED)
        .map(MovementRestMapper::categoryName).collect(Collectors.joining(", "));
    public static final String TAX_TYPES = "ITBIS, IR17, IR3, TSS, ISR, OTHER";
    public static final String ACCOUNT_TYPES = "CASH, BANK, CARD";

    private static final String TYPE = "MOVEMENT_TYPE_";
    private static final String ORIGIN = "MOVEMENT_ORIGIN_";
    private static final String TAX = "MOVEMENT_TAX_TYPE_";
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

    public static MovementTaxType parseTaxType(String value) {
        return parse(value, TAX, MovementTaxType.class, MovementTaxType.MOVEMENT_TAX_TYPE_UNSPECIFIED);
    }

    public static String categoryName(MovementCategory category) {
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

    public static List<MoneyAccountBody> toAccounts(ListMoneyAccountsResponse response) {
        return response.getAccountsList().stream().map(MovementRestMapper::toAccount).toList();
    }

    public static MoneyAccountBody toAccount(MoneyAccount moneyAccount) {
        return new MoneyAccountBody(moneyAccount.getId(), emptyToNull(moneyAccount.getName()),
            accountNameCode(moneyAccount.getNameCode()),
            domainName(moneyAccount.getType(), ACCOUNT), moneyAccount.getActive());
    }

    public static List<AccountBalanceBody> toBalances(ListAccountBalancesResponse response) {
        return response.getBalancesList().stream().map(MovementRestMapper::toBalance).toList();
    }

    public static AccountBalanceBody toBalance(AccountBalance accountBalance) {
        var moneyAccount = accountBalance.getAccount();
        return new AccountBalanceBody(moneyAccount.getId(), emptyToNull(moneyAccount.getName()),
            accountNameCode(moneyAccount.getNameCode()),
            domainName(moneyAccount.getType(), ACCOUNT), moneyAccount.getActive(),
            emptyToNull(accountBalance.getStartingBalance()), emptyToNull(accountBalance.getStartingDate()),
            emptyToNull(accountBalance.getOpeningBalance()), emptyToNull(accountBalance.getClosingBalance()));
    }

    public static MovementPageBody toMovements(ListMovementsResponse response) {
        var page = response.getPage();
        return new MovementPageBody(response.getMovementsList().stream().map(MovementRestMapper::toRow).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            toSummary(response.getSummary()));
    }

    public static MovementDetailBody toDetail(MovementDetailResponse response) {
        var movementBody = toRow(response.getMovement());
        return new MovementDetailBody(movementBody.id(), movementBody.number(), movementBody.date(),
            movementBody.concept(), movementBody.conceptCode(), movementBody.sourceNumber(),
            movementBody.category(), movementBody.type(), movementBody.origin(),
            movementBody.method(), movementBody.amount(), movementBody.voided(),
            response.hasAccount() ? toAccountRef(response.getAccount()) : null,
            response.hasDestinationAccount() ? toAccountRef(response.getDestinationAccount()) : null,
            emptyToNull(response.getParty()), emptyToNull(response.getReference()), emptyToNull(response.getNotes()),
            emptyToNull(response.getSourceId()), emptyToNull(response.getCreatedBy()),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            emptyToNull(response.getVoidReason()), emptyToNull(response.getVoidedBy()),
            response.hasVoidedAt() ? toInstant(response.getVoidedAt()) : null,
            response.hasSupport() ? toSupport(response.getSupport()) : null,
            response.getTaxType() == MovementTaxType.MOVEMENT_TAX_TYPE_UNSPECIFIED ? null
            : domainName(response.getTaxType(), TAX));
    }

    private static MovementBody toRow(Movement movement) {
        return new MovementBody(movement.getId(), movement.getNumber(), movement.getDate(),
            emptyToNull(movement.getConcept()),
            conceptName(movement.getConceptCode()), emptyToNull(movement.getSourceNumber()),
            movement.getCategory() == MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED ? null
            : categoryName(movement.getCategory()),
            domainName(movement.getType(), TYPE), domainName(movement.getOrigin(), ORIGIN),
            movement.getMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
            : domainName(movement.getMethod(), METHOD),
            movement.getAmount(), movement.getVoided());
    }

    private static MovementDetailBody.Support toSupport(MovementSupport movementSupport) {
        return new MovementDetailBody.Support(movementSupport.getFileName(), movementSupport.getContentType(),
            movementSupport.getSize(), movementSupport.getUploadedBy(),
            toInstant(movementSupport.getUploadedAt()));
    }

    private static MovementSummaryBody toSummary(MovementSummary movementSummary) {
        return new MovementSummaryBody(movementSummary.getIncome(), movementSummary.getExpense(),
            movementSummary.getNet(),
            emptyToNull(movementSummary.getOpeningBalance()), emptyToNull(movementSummary.getClosingBalance()),
            movementSummary.getByDayList().stream()
                .map(movementDayFlow -> new MovementSummaryBody.DayFlow(movementDayFlow.getDay(),
                    movementDayFlow.getIncome(), movementDayFlow.getExpense())).toList(),
            movementSummary.getExpensesByCategoryList().stream()
                .map(movementCategoryTotal ->
                    new MovementSummaryBody.CategoryTotal(categoryName(movementCategoryTotal.getCategory()),
                        movementCategoryTotal.getTotal())).toList(),
            movementSummary.getCategoriesList().stream().map(MovementRestMapper::categoryName).toList());
    }

    private static String accountNameCode(MoneyAccountName nameCode) {
        return nameCode == MoneyAccountName.MONEY_ACCOUNT_NAME_UNSPECIFIED ? null
            : domainName(nameCode, "MONEY_ACCOUNT_NAME_");
    }

    private static MoneyAccountBody.Ref toAccountRef(MoneyAccountRef account) {
        return new MoneyAccountBody.Ref(account.getId(), emptyToNull(account.getName()),
            accountNameCode(account.getNameCode()));
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) return null;
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException exception) {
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

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }
}
