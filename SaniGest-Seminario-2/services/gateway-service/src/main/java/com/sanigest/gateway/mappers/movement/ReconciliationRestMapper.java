package com.sanigest.gateway.mappers.movement;

import com.sanigest.contract.billing.v1.AccountMovement;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsResponse;
import com.sanigest.contract.billing.v1.ReconciliationCount;
import com.sanigest.contract.billing.v1.ReconciliationResponse;
import com.sanigest.contract.billing.v1.StatementLine;
import com.sanigest.contract.billing.v1.StatementLineStatus;
import com.sanigest.gateway.dtos.movement.ReconciliationBody;

import java.time.Instant;

/** Converts the bank reconciliation's gRPC responses into the REST bodies. */
public final class ReconciliationRestMapper {

    public static final String STATUSES = "PENDING, RECONCILED";

    private ReconciliationRestMapper() {}

    public static StatementLineStatus parseStatus(String value) {
        return switch (value) {
            case "PENDING" -> StatementLineStatus.STATEMENT_LINE_STATUS_PENDING;
            case "RECONCILED" -> StatementLineStatus.STATEMENT_LINE_STATUS_RECONCILED;
            default -> null;
        };
    }

    public static ReconciliationBody toReconciliation(ReconciliationResponse response) {
        var page = response.getPage();
        var reconciliationSummary = response.getSummary();
        return new ReconciliationBody(response.getLinesList().stream().map(ReconciliationRestMapper::toLine).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new ReconciliationBody.Summary(reconciliationSummary.getLines(), reconciliationSummary.getPendingLines(),
                reconciliationSummary.getSuggestedLines(), reconciliationSummary.getPendingMovements(),
                reconciliationSummary.getStatementNet(), reconciliationSummary.getMovementsNet(),
                reconciliationSummary.getDifference()),
            response.getIncluded());
    }

    public static ReconciliationBody.MovementPage toMovements(ListUnreconciledMovementsResponse response) {
        var page = response.getPage();
        return new ReconciliationBody.MovementPage(response.getMovementsList().stream()
            .map(ReconciliationRestMapper::toMovement).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static ReconciliationBody.Line toLine(StatementLine statementLine) {
        return new ReconciliationBody.Line(statementLine.getId(), statementLine.getDate(),
            statementLine.getDescription(), emptyToNull(statementLine.getReference()),
            statementLine.getAmount(), statementLine.getMovementsList().stream()
            .map(ReconciliationRestMapper::toMovement).toList(),
            statementLine.hasSuggestion() ? toMovement(statementLine.getSuggestion()) : null,
            emptyToNull(statementLine.getReconciledBy()),
            statementLine.hasReconciledAt()
            ? Instant.ofEpochSecond(statementLine.getReconciledAt().getSeconds(),
                statementLine.getReconciledAt().getNanos()) : null);
    }

    public static ReconciliationBody.Count count(ReconciliationCount reconciliationCount) {
        return new ReconciliationBody.Count(reconciliationCount.getCount());
    }

    private static ReconciliationBody.Movement toMovement(AccountMovement accountMovement) {
        return new ReconciliationBody.Movement(accountMovement.getId(), accountMovement.getNumber(),
            accountMovement.getDate(), emptyToNull(accountMovement.getConcept()),
            MovementRestMapper.conceptName(accountMovement.getConceptCode()),
            emptyToNull(accountMovement.getSourceNumber()), emptyToNull(accountMovement.getParty()),
            emptyToNull(accountMovement.getReference()), accountMovement.getAmount(),
            MovementRestMapper.originName(accountMovement.getOrigin()));
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
