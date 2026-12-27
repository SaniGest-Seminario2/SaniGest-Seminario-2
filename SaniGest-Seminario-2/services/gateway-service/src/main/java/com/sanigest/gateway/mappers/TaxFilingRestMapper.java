package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.SubscriptionRestMapper.instant;

import com.sanigest.contract.company.v1.TaxFilingEvent;
import com.sanigest.contract.company.v1.TaxFilingsResponse;
import com.sanigest.gateway.dtos.TaxFilingsBody;

public final class TaxFilingRestMapper {

    private TaxFilingRestMapper() {}

    public static TaxFilingsBody filings(TaxFilingsResponse r) {
        return new TaxFilingsBody(r.getCompanyId(), r.getMonth(),
            r.getFilingsList().stream().map(TaxFilingRestMapper::event).toList(),
            r.getEventsList().stream().map(TaxFilingRestMapper::event).toList());
    }

    private static TaxFilingsBody.Event event(TaxFilingEvent e) {
        return new TaxFilingsBody.Event(e.getForm(), e.getFiled() ? "FILED" : "UNDONE", blankToNull(e.getFiledOn()),
            blankToNull(e.getActorName()), instant(e.getOccurredAt()));
    }
}
