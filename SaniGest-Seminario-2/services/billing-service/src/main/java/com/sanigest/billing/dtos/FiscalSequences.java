package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.SimulatedResult;

import java.util.List;

/**
 * @param electronicAvailable hay un proveedor de facturación electrónica configurado
 * @param simulatedResult     {@code null} si el proveedor no es el simulado
 * @param voids               números anulados, los más recientes primero
 */
public record FiscalSequences(List<FiscalSequence> sequences, boolean electronicAvailable,
        SimulatedResult simulatedResult, List<VoidedRange> voids) {}
