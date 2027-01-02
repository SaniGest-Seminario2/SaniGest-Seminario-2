package com.sanigest.gateway.mappers.company;

import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.formatInstant;

import com.sanigest.contract.company.v1.MonthClosingResponse;
import com.sanigest.gateway.dtos.company.MonthClosingBody;

public final class MonthClosingRestMapper {

    private MonthClosingRestMapper() {}

    public static MonthClosingBody toClosing(MonthClosingResponse response) {
        return new MonthClosingBody(response.getCompanyId(), blankToNull(response.getClosedThrough()),
            response.getLastClosableMonth(),
            response.getEventsList().stream()
            .map(closingEvent -> new MonthClosingBody.Event(closingEvent.getClosed() ? "CLOSED" : "REOPENED",
                closingEvent.getMonth(), blankToNull(closingEvent.getReason()),
                blankToNull(closingEvent.getActorName()), formatInstant(closingEvent.getOccurredAt())))
                .toList());
    }
}
