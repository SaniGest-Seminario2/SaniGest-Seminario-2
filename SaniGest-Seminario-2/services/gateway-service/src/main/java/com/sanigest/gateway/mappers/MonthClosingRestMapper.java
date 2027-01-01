package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.SubscriptionRestMapper.formatInstant;

import com.sanigest.contract.company.v1.MonthClosingResponse;
import com.sanigest.gateway.dtos.MonthClosingBody;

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
