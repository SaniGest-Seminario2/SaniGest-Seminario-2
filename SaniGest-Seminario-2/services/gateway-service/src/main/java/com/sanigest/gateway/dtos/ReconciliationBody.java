package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Conciliación de una cuenta en un período. Los importes llevan signo: positivo, entra en la cuenta.
 *
 * @param summary  de todo el período, sin el filtro de estado
 * @param included si el plan permite importar y conciliar
 */
public record ReconciliationBody(List<Line> items, int page, int size, long totalElements, int totalPages, Summary summary,
    boolean included) {

    /**
     * @param reference    {@code null} si el banco no la da
     * @param movements    con los que está conciliada; vacío si está pendiente
     * @param suggestion   única coincidencia de una pendiente, o {@code null}
     * @param reconciledBy {@code null} si está pendiente, igual que {@code reconciledAt}
     */
    public record Line(String id, String date, String description, String reference, String amount, List<Movement> movements,
        Movement suggestion, String reconciledBy, Instant reconciledAt) {}

    public record Movement(String id, String number, String date, String concept, String party, String reference,
        String amount, String origin) {}

    public record Summary(long lines, long pendingLines, long suggestedLines, long pendingMovements, String statementNet,
        String movementsNet, String difference) {}

    /** Movimientos sin conciliar. */
    public record MovementPage(List<Movement> items, int page, int size, long totalElements, int totalPages) {}

    /** Líneas conciliadas o eliminadas de una vez. */
    public record Count(int count) {}
}
