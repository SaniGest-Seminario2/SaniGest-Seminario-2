package com.sanigest.gateway.mappers.company;

import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.formatInstant;

import com.sanigest.contract.company.v1.TaxFilingEvent;
import com.sanigest.contract.company.v1.TaxFilingsResponse;
import com.sanigest.gateway.dtos.company.TaxFilingsBody;

public final class TaxFilingRestMapper {

    private TaxFilingRestMapper() {}

    public static TaxFilingsBody toFilings(TaxFilingsResponse response) {
        return new TaxFilingsBody(response.getCompanyId(), response.getMonth(),
            response.getFilingsList().stream().map(TaxFilingRestMapper::toEvent).toList(),
            response.getEventsList().stream().map(TaxFilingRestMapper::toEvent).toList());
    }

    private static TaxFilingsBody.Event toEvent(TaxFilingEvent taxFilingEvent) {
        return new TaxFilingsBody.Event(taxFilingEvent.getForm(), taxFilingEvent.getFiled() ? "FILED" : "UNDONE",
            blankToNull(taxFilingEvent.getFiledOn()),
            blankToNull(taxFilingEvent.getActorName()), formatInstant(taxFilingEvent.getOccurredAt()));
    }
}
