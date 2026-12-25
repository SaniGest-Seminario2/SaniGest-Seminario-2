package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Rangos de comprobantes de la empresa. {@code rangeEnd} y {@code expiresOn} son {@code null} sin rango cargado o sin
 * vencimiento; {@code simulatedResult}, si el proveedor electrónico no es el simulado.
 */
public record FiscalSequencesBody(List<Sequence> sequences, boolean electronicAvailable, String simulatedResult) {

    public record Sequence(String series, long next, Long rangeEnd, String expiresOn) {}
}
