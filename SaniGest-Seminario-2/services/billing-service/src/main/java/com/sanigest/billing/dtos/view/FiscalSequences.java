package com.sanigest.billing.dtos.view;

import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.status.SimulatedResult;

import java.util.List;

/**
 * @param electronicAvailable an electronic invoicing provider is configured
 * @param simulatedResult     {@code null} if the provider is not the simulated one
 * @param voids               voided numbers, most recent first
 */
public record FiscalSequences(List<FiscalSequence> sequences, boolean electronicAvailable,
        SimulatedResult simulatedResult, List<VoidedRange> voids) {}
