package com.sanigest.billing.mappers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** What was entered by hand in the IT-1 draft: what is absent is zero and what is invalid is rejected per field. */
class TaxReportGrpcMapperTest {

    private final TaxReportGrpcMapper mapper = new TaxReportGrpcMapper();

    @Test
    void whatIsMissingIsZero() {
        var entries = mapper.toEntries(It1Draft.newBuilder().setCardWithheld("12.5").build());
        assertEquals(new BigDecimal("12.5"), entries.cardWithheld());
        assertTrue(entries.amounts().entrySet().stream()
            .allMatch(entry -> entry.getKey().equals("cardWithheld") || entry.getValue().signum() == 0));
    }

    @Test
    void theAmountsAndTheAdjustmentAreValidated() {
        rejects("previousCredit", It1Draft.newBuilder().setPreviousCredit("-1"));
        rejects("compensable", It1Draft.newBuilder().setCompensable("1.234"));
        rejects("adjustmentCount", It1Draft.newBuilder().setAdjustmentAmount("100"));
        rejects("adjustmentCount", It1Draft.newBuilder().setAdjustmentCount(2));
        rejects("adjustmentCount", It1Draft.newBuilder().setAdjustmentCount(-1).setAdjustmentAmount("100"));
        assertEquals(2, mapper.toEntries(It1Draft.newBuilder().setAdjustmentCount(2).setAdjustmentAmount("100").build())
            .adjustmentCount());
    }

    private void rejects(String field, It1Draft.Builder draft) {
        var message = assertThrows(ServiceException.class, () -> mapper.toEntries(draft.build())).getMessage();
        assertTrue(message.startsWith(field + ": "), message);
    }
}
