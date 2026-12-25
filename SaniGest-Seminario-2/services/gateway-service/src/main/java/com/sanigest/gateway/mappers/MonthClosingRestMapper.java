package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.SubscriptionRestMapper.instant;

import com.sanigest.contract.company.v1.MonthClosingResponse;
import com.sanigest.gateway.dtos.MonthClosingBody;

public final class MonthClosingRestMapper {

    private MonthClosingRestMapper() {}

    public static MonthClosingBody closing(MonthClosingResponse r) {
        return new MonthClosingBody(r.getCompanyId(), blankToNull(r.getClosedThrough()), r.getLastClosableMonth(),
            r.getEventsList().stream().map(e -> new MonthClosingBody.Event(e.getClosed() ? "CLOSED" : "REOPENED",
                e.getMonth(), blankToNull(e.getReason()), blankToNull(e.getActorName()), instant(e.getOccurredAt())))
                .toList());
    }
}
