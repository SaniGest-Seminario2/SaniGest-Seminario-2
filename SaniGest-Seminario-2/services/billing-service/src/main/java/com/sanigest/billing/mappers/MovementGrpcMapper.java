package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.canonicalUuid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDate;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDecimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toTimestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseUuid;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.google.protobuf.ByteString;
import com.sanigest.billing.dtos.command.AttachSupportCommand;
import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.dtos.page.MovementPage;
import com.sanigest.billing.dtos.query.MovementQuery;
import com.sanigest.billing.dtos.report.CashFlow;
import com.sanigest.billing.dtos.summary.AccountBalance;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.enums.type.MovementTaxType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.exceptions.MovementErrors;
import com.sanigest.billing.policy.MovementPolicy;
import com.sanigest.billing.policy.SupportPolicy;
import com.sanigest.billing.utils.export.MovementCsv;
import com.sanigest.contract.billing.v1.AttachSupportRequest;
import com.sanigest.contract.billing.v1.CashFlowActivity;
import com.sanigest.contract.billing.v1.CashFlowLine;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.ExportMovementsRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccountRef;
import com.sanigest.contract.billing.v1.MovementCategoryTotal;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementDayFlow;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementSummary;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.utils.text.Languages;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Translates between the income and expenses gRPC contract and the domain, with the same form rules as
 * {@link InvoiceGrpcMapper} and then {@link MovementPolicy}. A single INVALID_ARGUMENT with all the errors.
 */
@Component
public class MovementGrpcMapper {

    private static final String TYPE = "MOVEMENT_TYPE_";
    private static final String ORIGIN = "MOVEMENT_ORIGIN_";
    static final String CATEGORY = "MOVEMENT_CATEGORY_";
    private static final String TAX = "MOVEMENT_TAX_TYPE_";
    static final String CONCEPT = "MOVEMENT_CONCEPT_";
    private static final String ACCOUNT = "MONEY_ACCOUNT_TYPE_";
    private static final String ACCOUNT_NAME = "MONEY_ACCOUNT_NAME_";
    private static final String ACTIVITY = "CASH_FLOW_ACTIVITY_";
    private static final String METHOD = "PAYMENT_METHOD_";
    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_QUERY = 100;

    public MovementQuery toQuery(ListMovementsRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > MAX_PAGE) errors.reject("page",
            "between(min=0|max=" + MAX_PAGE + ")");
        int size = request.getSize() == 0 ? DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "between(min=1|max=" + MAX_SIZE + ")");
        String text = request.getQuery().strip();
        if (text.length() > MAX_QUERY) errors.reject("search", "maxCharactersExceeded(max=" + MAX_QUERY + ")");
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        var query = new MovementQuery(request.getCompanyId(), request.getPage(), size, text, from, to,
            toDomain(MovementType.class, request.getType(), TYPE, null, "type", errors),
            toDomain(MovementOrigin.class, request.getOrigin(), ORIGIN, null, "origin", errors),
            toDomain(PaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            toCategory(request.getCategory(), errors));
        throwIfInvalid(errors);
        return query;
    }

    public RegisterMovementCommand toCommand(RegisterMovementRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var command = new RegisterMovementCommand(request.getCompanyId(),
            toDomain(MovementType.class, request.getType(), TYPE, null, "type", errors),
            parseDate(request.getDate(), "date", errors), toCategory(request.getCategory(), errors),
            toDomain(MovementTaxType.class, request.getTaxType(), TAX, null, "taxType", errors),
            blankToNull(request.getConcept()),
            toDomain(PaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            parseUuid(request.getAccountId(), "account", errors),
            parseUuid(request.getDestinationAccountId(), "destinationAccount", errors),
            blankToNull(request.getParty()), blankToNull(request.getReference()),
            parseDecimal(request.getAmount(), "amount", errors),
            blankToNull(request.getNotes()), parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors));
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public VoidMovementCommand toCommand(VoidMovementRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var command = new VoidMovementCommand(request.getCompanyId(), toMovementId(request.getMovementId()),
            blankToNull(request.getReason()));
        var errors = new ValidationErrors();
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public AttachSupportCommand toCommand(AttachSupportRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var command = new AttachSupportCommand(request.getCompanyId(), toMovementId(request.getMovementId()),
            SupportPolicy.cleanName(request.getFileName()), request.getContentType(),
            request.getContent().toByteArray());
        var errors = new ValidationErrors();
        SupportPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public SupportFile toFile(MovementSupport movementSupport) {
        return SupportFile.newBuilder().setFileName(movementSupport.getFileName())
            .setContentType(movementSupport.getContentType())
            .setContent(ByteString.copyFrom(movementSupport.getContent())).build();
    }

    /** The language of whoever exports. */
    public String toLanguage(ExportMovementsRequest request) {
        if (!Languages.SUPPORTED.contains(request.getLanguage())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "language: valueNotAllowedList(values=" + String.join(", ", Languages.SUPPORTED) + ")");
        }
        return request.getLanguage();
    }

    public MovementExport toExport(List<Movement> movements, String language) {
        return MovementExport.newBuilder().setContent(ByteString.copyFrom(MovementCsv.of(movements, language))).build();
    }

    /** An id that is not a canonical UUID does not identify any movement: NOT_FOUND. */
    public UUID toMovementId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw MovementErrors.notFound();
        return id;
    }

    public com.sanigest.contract.billing.v1.Movement toRow(Movement movement) {
        var builder = com.sanigest.contract.billing.v1.Movement.newBuilder()
            .setId(movement.getId().toString())
            .setNumber(movement.getNumber())
            .setDate(movement.getDate().toString())
            .setConcept(orEmpty(movement.getConcept()))
            .setSourceNumber(orEmpty(movement.getSourceNumber()))
            .setType(toProto(com.sanigest.contract.billing.v1.MovementType.class, TYPE, movement.getType()))
            .setOrigin(toProto(com.sanigest.contract.billing.v1.MovementOrigin.class, ORIGIN, movement.getOrigin()))
            .setAmount(formatMoney(movement.getAmount()))
            .setVoided(movement.isVoided());
        if (movement.getMethod() != null) {
            builder.setMethod(toProto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD,
                movement.getMethod()));
        }
        if (movement.getCategory() != null) builder.setCategory(toCode(movement.getCategory()));
        if (movement.getConceptCode() != null) builder.setConceptCode(toProto(MovementConcept.class, CONCEPT,
            movement.getConceptCode()));
        return builder.build();
    }

    private static com.sanigest.contract.billing.v1.MovementCategory toCode(MovementCategory category) {
        return toProto(com.sanigest.contract.billing.v1.MovementCategory.class, CATEGORY, category);
    }

    private static MovementCategory toCategory(com.sanigest.contract.billing.v1.MovementCategory category,
        ValidationErrors errors) {
        return toDomain(MovementCategory.class, category, CATEGORY, null, "category", errors);
    }

    public MovementDetailResponse toDetail(Movement movement) {
        var builder = MovementDetailResponse.newBuilder()
            .setMovement(toRow(movement))
            .setParty(orEmpty(movement.getParty()))
            .setReference(orEmpty(movement.getReference()))
            .setNotes(orEmpty(movement.getNotes()))
            .setSourceId(movement.getSourceId() == null ? "" : movement.getSourceId().toString())
            .setCreatedBy(orEmpty(movement.getCreatedByName()))
            .setCreatedAt(toTimestamp(movement.getCreatedAt()));
        if (movement.getTaxType() != null) {
            builder.setTaxType(toProto(com.sanigest.contract.billing.v1.MovementTaxType.class, TAX, movement.getTaxType()));
        }
        if (movement.isVoided()) {
            builder.setVoidReason(movement.getVoidReason()).setVoidedBy(movement.getVoidedByName())
                .setVoidedAt(toTimestamp(movement.getVoidedAt()));
        }
        if (movement.getSupportName() != null) {
            builder.setSupport(com.sanigest.contract.billing.v1.MovementSupport.newBuilder()
                .setFileName(movement.getSupportName()).setContentType(movement.getSupportType())
                .setSize(movement.getSupportSize())
                .setUploadedBy(movement.getSupportUploadedByName())
                .setUploadedAt(toTimestamp(movement.getSupportUploadedAt())));
        }
        if (movement.getAccountId() != null) builder.setAccount(toAccountRef(movement.getAccountId(),
            movement.getAccountName(), movement.getAccountNameCode()));
        if (movement.getDestinationAccountId() != null) {
            builder.setDestinationAccount(toAccountRef(movement.getDestinationAccountId(),
                movement.getDestinationAccountName(), movement.getDestinationAccountNameCode()));
        }
        return builder.build();
    }

    public ListMovementsResponse toListResponse(MovementPage<com.sanigest.contract.billing.v1.Movement> result) {
        var page = result.page();
        var totals = result.summary();
        var summary = MovementSummary.newBuilder()
            .setIncome(formatMoney(totals.income()))
            .setExpense(formatMoney(totals.expense()))
            .setNet(formatMoney(totals.net()))
            .addAllCategories(totals.categories().stream().map(MovementGrpcMapper::toCode).toList())
            .setOpeningBalance(optionalMoney(AccountBalance.total(result.balances(), AccountBalance::opening)))
            .setClosingBalance(optionalMoney(AccountBalance.total(result.balances(), AccountBalance::closing)));
        totals.byDay().forEach(dayFlow -> summary.addByDay(MovementDayFlow.newBuilder().setDay(dayFlow.day().toString())
            .setIncome(formatMoney(dayFlow.income())).setExpense(formatMoney(dayFlow.expense()))));
        totals.expensesByCategory().forEach(categoryTotal ->
            summary.addExpensesByCategory(MovementCategoryTotal.newBuilder()
            .setCategory(toCode(categoryTotal.category())).setTotal(formatMoney(categoryTotal.total()))));
        return ListMovementsResponse.newBuilder()
            .addAllMovements(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(summary)
            .build();
    }

    public SaveMoneyAccountCommand toCommand(CreateMoneyAccountRequest request) {
        return toAccountCommand(request.getCompanyId(), null, request.getName(), request.getType(), true);
    }

    public SaveMoneyAccountCommand toCommand(UpdateMoneyAccountRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID id = canonicalUuid(request.getAccountId());
        if (id == null) throw MoneyAccountErrors.notFound();
        return toAccountCommand(request.getCompanyId(), id, request.getName(), request.getType(), request.getActive());
    }

    private static SaveMoneyAccountCommand toAccountCommand(long companyId, UUID id, String name,
            com.sanigest.contract.billing.v1.MoneyAccountType type, boolean active) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var command = new SaveMoneyAccountCommand(companyId, id, blankToNull(name),
            toDomain(MoneyAccountType.class, type, ACCOUNT, null, "type", errors), active);
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public com.sanigest.contract.billing.v1.MoneyAccount toAccount(MoneyAccount moneyAccount) {
        return com.sanigest.contract.billing.v1.MoneyAccount.newBuilder().setId(moneyAccount.getId().toString())
            .setName(orEmpty(moneyAccount.getName())).setNameCode(toNameCode(moneyAccount.getNameCode()))
            .setActive(moneyAccount.isActive())
            .setType(toProto(com.sanigest.contract.billing.v1.MoneyAccountType.class, ACCOUNT, moneyAccount.getType()))
            .build();
    }

    public ListMoneyAccountsResponse toAccounts(List<MoneyAccount> accounts) {
        return ListMoneyAccountsResponse.newBuilder()
            .addAllAccounts(accounts.stream().map(this::toAccount).toList()).build();
    }

    /** Period of the balances, already validated. */
    public BalanceRange toRange(ListAccountBalancesRequest request) {
        return toBalanceRange(request.getCompanyId(), request.getFrom(), request.getTo(), new ValidationErrors());
    }

    /** A cash flow belongs to a period: here both dates are required. */
    public BalanceRange toRange(CashFlowRequest request) {
        var errors = new ValidationErrors();
        if (request.getFrom().isBlank()) errors.reject("from", "required");
        if (request.getTo().isBlank()) errors.reject("to", "required");
        return toBalanceRange(request.getCompanyId(), request.getFrom(), request.getTo(), errors);
    }

    private static BalanceRange toBalanceRange(long companyId, String from, String to, ValidationErrors errors) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        var range = new BalanceRange(companyId, parseDate(from, "from", errors), parseDate(to, "to", errors));
        if (range.from() != null && range.to() != null && range.from().isAfter(range.to())) {
            errors.reject("from", "fromAfterTo");
        }
        throwIfInvalid(errors);
        return range;
    }

    public record BalanceRange(long companyId, LocalDate from, LocalDate to) {}

    public CashFlowResponse toCashFlow(CashFlow flow) {
        return CashFlowResponse.newBuilder()
            .addAllLines(flow.lines().stream().map(line -> CashFlowLine.newBuilder()
                .setActivity(toProto(CashFlowActivity.class, ACTIVITY, line.activity()))
                .setType(toProto(com.sanigest.contract.billing.v1.MovementType.class, TYPE, line.type()))
                .setCategory(toCode(line.category())).setTotal(formatMoney(line.total()))
                .setManual(line.manual()).build()).toList())
            .setOpeningBalance(optionalMoney(AccountBalance.total(flow.balances(), AccountBalance::opening)))
            .setClosingBalance(optionalMoney(AccountBalance.total(flow.balances(), AccountBalance::closing)))
            .build();
    }

    public StartingBalanceCommand toCommand(SetStartingBalanceRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID id = canonicalUuid(request.getAccountId());
        if (id == null) throw MoneyAccountErrors.notFound();
        var errors = new ValidationErrors();
        var command = new StartingBalanceCommand(request.getCompanyId(), id,
            parseDecimal(request.getAmount(), "amount", errors),
            parseDate(request.getDate(), "date", errors));
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public com.sanigest.contract.billing.v1.AccountBalance toBalance(AccountBalance accountBalance) {
        var account = accountBalance.account();
        return com.sanigest.contract.billing.v1.AccountBalance.newBuilder().setAccount(toAccount(account))
            .setStartingBalance(optionalMoney(account.getStartingBalance()))
            .setStartingDate(account.getStartingDate() == null ? "" : account.getStartingDate().toString())
            .setOpeningBalance(optionalMoney(accountBalance.opening()))
            .setClosingBalance(optionalMoney(accountBalance.closing())).build();
    }

    public ListAccountBalancesResponse toBalances(List<AccountBalance> balances) {
        return ListAccountBalancesResponse.newBuilder().addAllBalances(balances.stream().map(this::toBalance).toList())
            .build();
    }

    private static String optionalMoney(BigDecimal value) {
        return value == null ? "" : formatMoney(value);
    }

    private static MoneyAccountRef toAccountRef(UUID id, String name, MoneyAccountName nameCode) {
        return MoneyAccountRef.newBuilder().setId(id.toString()).setName(orEmpty(name))
            .setNameCode(toNameCode(nameCode)).build();
    }

    private static com.sanigest.contract.billing.v1.MoneyAccountName toNameCode(MoneyAccountName nameCode) {
        return nameCode == null ? com.sanigest.contract.billing.v1.MoneyAccountName.MONEY_ACCOUNT_NAME_UNSPECIFIED
            : toProto(com.sanigest.contract.billing.v1.MoneyAccountName.class, ACCOUNT_NAME, nameCode);
    }
}
