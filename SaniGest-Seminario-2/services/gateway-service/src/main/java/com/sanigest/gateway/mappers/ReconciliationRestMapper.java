package com.sanigest.gateway.mappers;

import com.sanigest.contract.billing.v1.AccountMovement;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsResponse;
import com.sanigest.contract.billing.v1.ReconciliationCount;
import com.sanigest.contract.billing.v1.ReconciliationResponse;
import com.sanigest.contract.billing.v1.StatementLine;
import com.sanigest.contract.billing.v1.StatementLineStatus;
import com.sanigest.gateway.dtos.ReconciliationBody;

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

    public static ReconciliationBody reconciliation(ReconciliationResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new ReconciliationBody(r.getLinesList().stream().map(ReconciliationRestMapper::line).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new ReconciliationBody.Summary(s.getLines(), s.getPendingLines(), s.getSuggestedLines(), s.getPendingMovements(),
                s.getStatementNet(), s.getMovementsNet(), s.getDifference()),
            r.getIncluded());
    }

    public static ReconciliationBody.MovementPage movements(ListUnreconciledMovementsResponse r) {
        var page = r.getPage();
        return new ReconciliationBody.MovementPage(r.getMovementsList().stream().map(ReconciliationRestMapper::movement).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static ReconciliationBody.Line line(StatementLine l) {
        return new ReconciliationBody.Line(l.getId(), l.getDate(), l.getDescription(), emptyToNull(l.getReference()),
            l.getAmount(), l.getMovementsList().stream().map(ReconciliationRestMapper::movement).toList(),
            l.hasSuggestion() ? movement(l.getSuggestion()) : null, emptyToNull(l.getReconciledBy()),
            l.hasReconciledAt() ? Instant.ofEpochSecond(l.getReconciledAt().getSeconds(), l.getReconciledAt().getNanos()) : null);
    }

    public static ReconciliationBody.Count count(ReconciliationCount r) {
        return new ReconciliationBody.Count(r.getCount());
    }

    private static ReconciliationBody.Movement movement(AccountMovement m) {
        return new ReconciliationBody.Movement(m.getId(), m.getNumber(), m.getDate(), emptyToNull(m.getConcept()),
            MovementRestMapper.conceptName(m.getConceptCode()), emptyToNull(m.getSourceNumber()), emptyToNull(m.getParty()),
            emptyToNull(m.getReference()), m.getAmount(), MovementRestMapper.originName(m.getOrigin()));
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
