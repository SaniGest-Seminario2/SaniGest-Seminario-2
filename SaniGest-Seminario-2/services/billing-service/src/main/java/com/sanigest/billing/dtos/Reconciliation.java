package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.StatementLine;

import java.math.BigDecimal;
import java.util.List;

/** Estado de la conciliación de una cuenta en un período. */
public record Reconciliation(PageResult<Line> lines, Summary summary) {

    /**
     * @param movements  con los que está conciliada; vacío si está pendiente
     * @param suggestion única coincidencia de una pendiente; {@code null} si no hay
     */
    public record Line(StatementLine line, List<Movement> movements, Movement suggestion) {}

    /**
     * De todo el período, sin el filtro de estado.
     *
     * @param statementNet entradas menos salidas según el banco
     * @param movementsNet entradas menos salidas registradas
     */
    public record Summary(long lines, long pendingLines, long suggestedLines, long pendingMovements,
            BigDecimal statementNet, BigDecimal movementsNet) {

        public BigDecimal difference() {
            return statementNet.subtract(movementsNet);
        }
    }
}
