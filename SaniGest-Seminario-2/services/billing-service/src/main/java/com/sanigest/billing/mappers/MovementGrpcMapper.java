package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.canonicalUuid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.date;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.decimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.timestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.uuid;
import static com.sanigest.billing.utils.Texts.blankToNull;

import com.google.protobuf.ByteString;
import com.sanigest.billing.dtos.AccountBalance;
import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.billing.dtos.CashFlow;
import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.StartingBalanceCommand;
import com.sanigest.billing.dtos.VoidMovementCommand;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.enums.MoneyAccountType;
import com.sanigest.billing.enums.MovementCategory;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.exceptions.MovementErrors;
import com.sanigest.billing.policy.MovementPolicy;
import com.sanigest.billing.policy.SupportPolicy;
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
import com.sanigest.contract.billing.v1.MovementDayFlow;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementSummary;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.Languages;
import com.sanigest.validation.ValidationErrors;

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
    static final String CONCEPT = "MOVEMENT_CONCEPT_";
    private static final String ACCOUNT = "MONEY_ACCOUNT_TYPE_";
    private static final String ACTIVITY = "CASH_FLOW_ACTIVITY_";
    private static final String METHOD = "PAYMENT_METHOD_";
    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_QUERY = 100;

    public MovementQuery toQuery(ListMovementsRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (r.getPage() < 0 || r.getPage() > MAX_PAGE) errors.reject("page", "between(min=0|max=" + MAX_PAGE + ")");
        int size = r.getSize() == 0 ? DEFAULT_SIZE : r.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "between(min=1|max=" + MAX_SIZE + ")");
        String text = r.getQuery().strip();
        if (text.length() > MAX_QUERY) errors.reject("search", "maxCharactersExceeded(max=" + MAX_QUERY + ")");
        LocalDate from = date(r.getFrom(), "from", errors);
        LocalDate to = date(r.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        var query = new MovementQuery(r.getCompanyId(), r.getPage(), size, text, from, to,
            toDomain(MovementType.class, r.getType(), TYPE, null, "type", errors),
            toDomain(MovementOrigin.class, r.getOrigin(), ORIGIN, null, "origin", errors),
            toDomain(PaymentMethod.class, r.getMethod(), METHOD, null, "method", errors),
            category(r.getCategory(), errors));
        throwIfInvalid(errors);
        return query;
    }

    public RegisterMovementCommand toCommand(RegisterMovementRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var command = new RegisterMovementCommand(r.getCompanyId(),
            toDomain(MovementType.class, r.getType(), TYPE, null, "type", errors),
            date(r.getDate(), "date", errors), category(r.getCategory(), errors), blankToNull(r.getConcept()),
            toDomain(PaymentMethod.class, r.getMethod(), METHOD, null, "method", errors),
            uuid(r.getAccountId(), "account", errors),
            uuid(r.getDestinationAccountId(), "destinationAccount", errors),
            blankToNull(r.getParty()), blankToNull(r.getReference()), decimal(r.getAmount(), "amount", errors),
            blankToNull(r.getNotes()), uuid(r.getIdempotencyKey(), "idempotencyKey", errors));
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public VoidMovementCommand toCommand(VoidMovementRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var command = new VoidMovementCommand(r.getCompanyId(), toMovementId(r.getMovementId()), blankToNull(r.getReason()));
        var errors = new ValidationErrors();
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public AttachSupportCommand toCommand(AttachSupportRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var command = new AttachSupportCommand(r.getCompanyId(), toMovementId(r.getMovementId()),
            SupportPolicy.cleanName(r.getFileName()), r.getContentType(), r.getContent().toByteArray());
        var errors = new ValidationErrors();
        SupportPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public SupportFile toFile(MovementSupport s) {
        return SupportFile.newBuilder().setFileName(s.getFileName()).setContentType(s.getContentType())
            .setContent(ByteString.copyFrom(s.getContent())).build();
    }

    /** The language of whoever exports. */
    public String toLanguage(ExportMovementsRequest r) {
        if (!Languages.SUPPORTED.contains(r.getLanguage())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "language: valueNotAllowedList(values=" + String.join(", ", Languages.SUPPORTED) + ")");
        }
        return r.getLanguage();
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

    public com.sanigest.contract.billing.v1.Movement toRow(Movement m) {
        var builder = com.sanigest.contract.billing.v1.Movement.newBuilder()
            .setId(m.getId().toString())
            .setNumber(m.getNumber())
            .setDate(m.getDate().toString())
            .setConcept(orEmpty(m.getConcept()))
            .setSourceNumber(orEmpty(m.getSourceNumber()))
            .setType(proto(com.sanigest.contract.billing.v1.MovementType.class, TYPE, m.getType()))
            .setOrigin(proto(com.sanigest.contract.billing.v1.MovementOrigin.class, ORIGIN, m.getOrigin()))
            .setAmount(money(m.getAmount()))
            .setVoided(m.isVoided());
        if (m.getMethod() != null) {
            builder.setMethod(proto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD, m.getMethod()));
        }
        if (m.getCategory() != null) builder.setCategory(code(m.getCategory()));
        if (m.getConceptCode() != null) builder.setConceptCode(proto(MovementConcept.class, CONCEPT, m.getConceptCode()));
        return builder.build();
    }

    private static com.sanigest.contract.billing.v1.MovementCategory code(MovementCategory category) {
        return proto(com.sanigest.contract.billing.v1.MovementCategory.class, CATEGORY, category);
    }

    private static MovementCategory category(com.sanigest.contract.billing.v1.MovementCategory category, ValidationErrors errors) {
        return toDomain(MovementCategory.class, category, CATEGORY, null, "category", errors);
    }

    public MovementDetailResponse toDetail(Movement m) {
        var builder = MovementDetailResponse.newBuilder()
            .setMovement(toRow(m))
            .setParty(orEmpty(m.getParty()))
            .setReference(orEmpty(m.getReference()))
            .setNotes(orEmpty(m.getNotes()))
            .setSourceId(m.getSourceId() == null ? "" : m.getSourceId().toString())
            .setCreatedBy(orEmpty(m.getCreatedByName()))
            .setCreatedAt(timestamp(m.getCreatedAt()));
        if (m.isVoided()) {
            builder.setVoidReason(m.getVoidReason()).setVoidedBy(m.getVoidedByName())
                .setVoidedAt(timestamp(m.getVoidedAt()));
        }
        if (m.getSupportName() != null) {
            builder.setSupport(com.sanigest.contract.billing.v1.MovementSupport.newBuilder()
                .setFileName(m.getSupportName()).setContentType(m.getSupportType()).setSize(m.getSupportSize())
                .setUploadedBy(m.getSupportUploadedByName()).setUploadedAt(timestamp(m.getSupportUploadedAt())));
        }
        if (m.getAccountId() != null) builder.setAccount(ref(m.getAccountId(), m.getAccountName()));
        if (m.getDestinationAccountId() != null) {
            builder.setDestinationAccount(ref(m.getDestinationAccountId(), m.getDestinationAccountName()));
        }
        return builder.build();
    }

    public ListMovementsResponse toListResponse(MovementPage<com.sanigest.contract.billing.v1.Movement> result) {
        var page = result.page();
        var totals = result.summary();
        var summary = MovementSummary.newBuilder()
            .setIncome(money(totals.income()))
            .setExpense(money(totals.expense()))
            .setNet(money(totals.net()))
            .addAllCategories(totals.categories().stream().map(MovementGrpcMapper::code).toList())
            .setOpeningBalance(optionalMoney(AccountBalance.total(result.balances(), AccountBalance::opening)))
            .setClosingBalance(optionalMoney(AccountBalance.total(result.balances(), AccountBalance::closing)));
        totals.byDay().forEach(d -> summary.addByDay(MovementDayFlow.newBuilder().setDay(d.day().toString())
            .setIncome(money(d.income())).setExpense(money(d.expense()))));
        totals.expensesByCategory().forEach(c -> summary.addExpensesByCategory(MovementCategoryTotal.newBuilder()
            .setCategory(code(c.category())).setTotal(money(c.total()))));
        return ListMovementsResponse.newBuilder()
            .addAllMovements(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(summary)
            .build();
    }

    public SaveMoneyAccountCommand toCommand(CreateMoneyAccountRequest r) {
        return account(r.getCompanyId(), null, r.getName(), r.getType(), true);
    }

    public SaveMoneyAccountCommand toCommand(UpdateMoneyAccountRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID id = canonicalUuid(r.getAccountId());
        if (id == null) throw MoneyAccountErrors.notFound();
        return account(r.getCompanyId(), id, r.getName(), r.getType(), r.getActive());
    }

    private static SaveMoneyAccountCommand account(long companyId, UUID id, String name,
            com.sanigest.contract.billing.v1.MoneyAccountType type, boolean active) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var command = new SaveMoneyAccountCommand(companyId, id, blankToNull(name),
            toDomain(MoneyAccountType.class, type, ACCOUNT, null, "type", errors), active);
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public com.sanigest.contract.billing.v1.MoneyAccount toAccount(MoneyAccount a) {
        return com.sanigest.contract.billing.v1.MoneyAccount.newBuilder().setId(a.getId().toString())
            .setName(a.getName()).setActive(a.isActive())
            .setType(proto(com.sanigest.contract.billing.v1.MoneyAccountType.class, ACCOUNT, a.getType())).build();
    }

    public ListMoneyAccountsResponse toAccounts(List<MoneyAccount> accounts) {
        return ListMoneyAccountsResponse.newBuilder()
            .addAllAccounts(accounts.stream().map(this::toAccount).toList()).build();
    }

    /** Period of the balances, already validated. */
    public BalanceRange toRange(ListAccountBalancesRequest r) {
        return range(r.getCompanyId(), r.getFrom(), r.getTo(), new ValidationErrors());
    }

    /** A cash flow belongs to a period: here both dates are required. */
    public BalanceRange toRange(CashFlowRequest r) {
        var errors = new ValidationErrors();
        if (r.getFrom().isBlank()) errors.reject("from", "required");
        if (r.getTo().isBlank()) errors.reject("to", "required");
        return range(r.getCompanyId(), r.getFrom(), r.getTo(), errors);
    }

    private static BalanceRange range(long companyId, String from, String to, ValidationErrors errors) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        var range = new BalanceRange(companyId, date(from, "from", errors), date(to, "to", errors));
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
                .setActivity(proto(CashFlowActivity.class, ACTIVITY, line.activity()))
                .setType(proto(com.sanigest.contract.billing.v1.MovementType.class, TYPE, line.type()))
                .setCategory(code(line.category())).setTotal(money(line.total()))
                .setManual(line.manual()).build()).toList())
            .setOpeningBalance(optionalMoney(AccountBalance.total(flow.balances(), AccountBalance::opening)))
            .setClosingBalance(optionalMoney(AccountBalance.total(flow.balances(), AccountBalance::closing)))
            .build();
    }

    public StartingBalanceCommand toCommand(SetStartingBalanceRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID id = canonicalUuid(r.getAccountId());
        if (id == null) throw MoneyAccountErrors.notFound();
        var errors = new ValidationErrors();
        var command = new StartingBalanceCommand(r.getCompanyId(), id, decimal(r.getAmount(), "amount", errors),
            date(r.getDate(), "date", errors));
        MovementPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public com.sanigest.contract.billing.v1.AccountBalance toBalance(AccountBalance b) {
        var account = b.account();
        return com.sanigest.contract.billing.v1.AccountBalance.newBuilder().setAccount(toAccount(account))
            .setStartingBalance(optionalMoney(account.getStartingBalance()))
            .setStartingDate(account.getStartingDate() == null ? "" : account.getStartingDate().toString())
            .setOpeningBalance(optionalMoney(b.opening())).setClosingBalance(optionalMoney(b.closing())).build();
    }

    public ListAccountBalancesResponse toBalances(List<AccountBalance> balances) {
        return ListAccountBalancesResponse.newBuilder().addAllBalances(balances.stream().map(this::toBalance).toList())
            .build();
    }

    private static String optionalMoney(BigDecimal value) {
        return value == null ? "" : money(value);
    }

    private static MoneyAccountRef ref(UUID id, String name) {
        return MoneyAccountRef.newBuilder().setId(id.toString()).setName(name).build();
    }
}
