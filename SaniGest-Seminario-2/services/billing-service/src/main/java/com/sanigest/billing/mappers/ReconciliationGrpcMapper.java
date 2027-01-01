package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.canonicalUuid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDate;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDecimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toTimestamp;

import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.view.Reconciliation;
import com.sanigest.billing.dtos.view.ReconciliationPeriod;
import com.sanigest.billing.dtos.view.ReconciliationView;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.exceptions.ReconciliationErrors;
import com.sanigest.contract.billing.v1.AccountMovement;
import com.sanigest.contract.billing.v1.GetReconciliationRequest;
import com.sanigest.contract.billing.v1.ImportStatementRequest;
import com.sanigest.contract.billing.v1.ImportStatementResponse;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsRequest;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsResponse;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.ReconciliationPeriodRequest;
import com.sanigest.contract.billing.v1.ReconciliationResponse;
import com.sanigest.contract.billing.v1.ReconciliationSummary;
import com.sanigest.contract.billing.v1.StatementLine;
import com.sanigest.contract.billing.v1.StatementLineStatus;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the bank reconciliation gRPC contract and the domain, with the form rules of {@link InvoiceGrpcMapper}. */
@Component
public class ReconciliationGrpcMapper {

    static final int MAX_MONTHS = 3;
    static final int MAX_MOVEMENTS = 100;
    private static final String ORIGIN = "MOVEMENT_ORIGIN_";

    /** Requested page, already validated. */
    public record Paging(int page, int size) {}

    public ReconciliationPeriod toPeriod(GetReconciliationRequest request) {
        return toPeriod(request.getCompanyId(), request.getAccountId(), request.getFrom(), request.getTo());
    }

    public ReconciliationPeriod toPeriod(ListUnreconciledMovementsRequest request) {
        return toPeriod(request.getCompanyId(), request.getAccountId(), request.getFrom(), request.getTo());
    }

    public ReconciliationPeriod toPeriod(ReconciliationPeriodRequest request) {
        return toPeriod(request.getCompanyId(), request.getAccountId(), request.getFrom(), request.getTo());
    }

    private ReconciliationPeriod toPeriod(long companyId, String accountId, String from, String to) {
        UUID account = toAccountId(companyId, accountId);
        var errors = new ValidationErrors();
        var start = parseDate(from, "from", errors);
        var end = parseDate(to, "to", errors);
        if (from.isBlank()) errors.reject("from", "required");
        if (to.isBlank()) errors.reject("to", "required");
        if (start != null && end != null) {
            if (start.isAfter(end)) errors.reject("from", "fromAfterTo");
            else if (!end.isBefore(start.plusMonths(MAX_MONTHS))) errors.reject("to", "periodTooLong(months=" + MAX_MONTHS + ")");
        }
        throwIfInvalid(errors);
        return new ReconciliationPeriod(companyId, account, start, end);
    }

    public Paging toPaging(int page, int requestedSize) {
        var errors = new ValidationErrors();
        int size = requestedSize == 0 ? MovementGrpcMapper.DEFAULT_SIZE : requestedSize;
        if (page < 0 || page > MovementGrpcMapper.MAX_PAGE) errors.reject("page", "between(min=0|max=" + MovementGrpcMapper.MAX_PAGE + ")");
        if (size < 1 || size > MovementGrpcMapper.MAX_SIZE) errors.reject("size", "between(min=1|max=" + MovementGrpcMapper.MAX_SIZE + ")");
        throwIfInvalid(errors);
        return new Paging(page, size);
    }

    public String toSearch(ListUnreconciledMovementsRequest request) {
        String text = request.getQuery().strip();
        if (text.length() > MovementGrpcMapper.MAX_QUERY) {
            throw invalidArgument("search", "maxCharactersExceeded(max=" + MovementGrpcMapper.MAX_QUERY + ")");
        }
        return text;
    }

    /** {@code null} = all. */
    public Boolean toOnlyReconciled(StatementLineStatus status) {
        return switch (status) {
            case STATEMENT_LINE_STATUS_UNSPECIFIED -> null;
            case STATEMENT_LINE_STATUS_PENDING -> false;
            case STATEMENT_LINE_STATUS_RECONCILED -> true;
            case UNRECOGNIZED -> throw invalidArgument("status", "valueNotAllowed");
        };
    }

    /** An id that is not a canonical UUID does not identify any receivable: NOT_FOUND. */
    public UUID toAccountId(long companyId, String value) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        UUID id = canonicalUuid(value);
        if (id == null) throw MoneyAccountErrors.notFound();
        return id;
    }

    public UUID toLineId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw ReconciliationErrors.lineNotFound();
        return id;
    }

    public Set<UUID> toMovementIds(List<String> values) {
        if (values.isEmpty() || values.size() > MAX_MOVEMENTS) {
            throw invalidArgument("movementIds", "itemsBetween(min=1|max=" + MAX_MOVEMENTS + ")");
        }
        var ids = new LinkedHashSet<UUID>();
        for (String value : values) {
            UUID id = canonicalUuid(value);
            if (id == null || !ids.add(id)) throw invalidArgument("movementIds", "uuidsNoRepeats");
        }
        return ids;
    }

    public List<StatementRow> toRows(ImportStatementRequest request) {
        return ImportRows.map(request.getRowsList(), row -> {
            var errors = new ValidationErrors();
            var line = new StatementRow(parseDate(row.getDate(), "date", errors), row.getDescription(),
                row.getReference(),
                parseSignedAmount(row.getAmount(), errors), row.getOccurrence());
            throwIfInvalid(errors);
            return line;
        });
    }

    public ImportStatementResponse toResponse(ImportResult result) {
        return ImportStatementResponse.newBuilder().setNewCount(result.newCount()).addAllExistingRows(result.existing()).build();
    }

    public ReconciliationResponse toResponse(ReconciliationView view, UUID accountId) {
        var summary = view.reconciliation().summary();
        var page = view.reconciliation().lines();
        return ReconciliationResponse.newBuilder()
            .addAllLines(page.items().stream().map(line -> toLine(line, accountId)).toList())
            .setPage(toPageInfo(page))
            .setSummary(ReconciliationSummary.newBuilder().setLines(summary.lines())
                .setPendingLines(summary.pendingLines())
                .setSuggestedLines(summary.suggestedLines()).setPendingMovements(summary.pendingMovements())
                .setStatementNet(formatMoney(summary.statementNet()))
                .setMovementsNet(formatMoney(summary.movementsNet()))
                .setDifference(formatMoney(summary.difference())))
            .setIncluded(view.included())
            .build();
    }

    public ListUnreconciledMovementsResponse toResponse(PageResult<Movement> page, UUID accountId) {
        return ListUnreconciledMovementsResponse.newBuilder()
            .addAllMovements(page.items().stream().map(movement -> toMovement(movement, accountId)).toList())
            .setPage(toPageInfo(page)).build();
    }

    public StatementLine toLine(Reconciliation.Line view, UUID accountId) {
        var line = view.line();
        var builder = StatementLine.newBuilder().setId(line.getId().toString()).setDate(line.getDate().toString())
            .setDescription(line.getDescription()).setReference(line.getReference())
            .setAmount(formatMoney(line.getAmount()))
            .addAllMovements(view.movements().stream().map(movement -> toMovement(movement, accountId)).toList());
        if (view.suggestion() != null) builder.setSuggestion(toMovement(view.suggestion(), accountId));
        if (line.isReconciled()) {
            builder.setReconciledBy(line.getReconciledByName()).setReconciledAt(toTimestamp(line.getReconciledAt()));
        }
        return builder.build();
    }

    /** What goes out of the account comes as negative. */
    private static BigDecimal parseSignedAmount(String value, ValidationErrors errors) {
        boolean negative = value.length() > 1 && value.startsWith("-");
        BigDecimal amount = parseDecimal(negative ? value.substring(1) : value, "amount", errors);
        return negative && amount != null ? amount.negate() : amount;
    }

    private static AccountMovement toMovement(Movement movement, UUID accountId) {
        var builder = AccountMovement.newBuilder();
        if (movement.getConceptCode() != null) {
            builder.setConceptCode(toProto(MovementConcept.class, MovementGrpcMapper.CONCEPT,
                movement.getConceptCode()));
        }
        return builder.setId(movement.getId().toString()).setNumber(movement.getNumber())
            .setDate(movement.getDate().toString()).setConcept(orEmpty(movement.getConcept()))
            .setSourceNumber(orEmpty(movement.getSourceNumber())).setParty(orEmpty(movement.getParty()))
            .setReference(orEmpty(movement.getReference())).setAmount(formatMoney(movement.amountIn(accountId)))
            .setOrigin(toProto(MovementOrigin.class, ORIGIN, movement.getOrigin())).build();
    }

    private static InvoicePageInfo toPageInfo(PageResult<?> page) {
        return InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
            .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()).build();
    }

    private static ServiceException invalidArgument(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }
}
