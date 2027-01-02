package com.sanigest.gateway.mappers.company;

import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.formatInstant;

import com.sanigest.contract.company.v1.AuditLogEntry;
import com.sanigest.contract.company.v1.ListAuditLogResponse;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.company.AuditLogEntryBody;

public final class AuditLogRestMapper {

    private AuditLogRestMapper() {}

    public static PageBody<AuditLogEntryBody> toPage(ListAuditLogResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getEntriesList().stream().map(AuditLogRestMapper::toEntry).toList(), page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static AuditLogEntryBody toEntry(AuditLogEntry entry) {
        return new AuditLogEntryBody(entry.getId(), formatInstant(entry.getOccurredAt()), blankToNull(entry.getActorUserId()),
            blankToNull(entry.getActorName()), entry.getAction(), blankToNull(entry.getDocumentType()),
            blankToNull(entry.getDocumentId()), blankToNull(entry.getDocumentNumber()), blankToNull(entry.getTargetUserId()),
            blankToNull(entry.getTargetName()), blankToNull(entry.getReason()),
            entry.getChangesList().stream().map(change -> new AuditLogEntryBody.Change(change.getField(),
                change.hasBefore() ? change.getBefore() : null, change.hasAfter() ? change.getAfter() : null)).toList(),
            entry.getOmittedChanges());
    }
}
