package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Reconciliation of an account in a period. The amounts are signed: positive, it comes into the
 * account.
 *
 * @param summary  of the whole period, without the status filter
 * @param included whether the plan allows importing and reconciling
 */
public record ReconciliationBody(List<Line> items, int page, int size, long totalElements, int totalPages, Summary summary,
    boolean included) {

    /**
     * @param reference    {@code null} if the bank does not provide it
     * @param movements    the ones it is reconciled with; empty if it is pending
     * @param suggestion   single match of a pending one, or {@code null}
     * @param reconciledBy {@code null} if it is pending, same as {@code reconciledAt}
     */
    public record Line(
        String id,
        String date,
        String description,
        @Nullable String reference,
        String amount,
        List<Movement> movements,
        @Nullable Movement suggestion,
        @Nullable String reconciledBy,
        @Nullable Instant reconciledAt
    ) {}

    public record Movement(
        String id,
        String number,
        String date,
        @Nullable String concept,
        @AllowedValues(of = MovementConcept.class) @Nullable String conceptCode,
        @Nullable String sourceNumber,
        @Nullable String party,
        @Nullable String reference,
        String amount,
        @AllowedValues(of = MovementOrigin.class) String origin
    ) {}

    public record Summary(long lines, long pendingLines, long suggestedLines, long pendingMovements, String statementNet,
        String movementsNet, String difference) {}

    /** Unreconciled movements. */
    public record MovementPage(List<Movement> items, int page, int size, long totalElements, int totalPages) {}

    /** Lines reconciled or deleted at once. */
    public record Count(int count) {}
}
