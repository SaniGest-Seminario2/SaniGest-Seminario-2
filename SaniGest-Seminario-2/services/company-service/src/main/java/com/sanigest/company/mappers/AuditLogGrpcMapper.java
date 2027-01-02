package com.sanigest.company.mappers;

import com.sanigest.company.dtos.query.AuditLogQuery;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.AuditLogEntry;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.contract.company.v1.AuditLogChange;
import com.sanigest.contract.company.v1.ListAuditLogRequest;
import com.sanigest.contract.company.v1.ListAuditLogResponse;
import com.sanigest.contract.company.v1.PageInfo;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.regex.Pattern;

/** Translation of the audit log between Protobuf and the internal model. It only validates the shape of the filters. */
public final class AuditLogGrpcMapper {

    private static final Pattern CODE = Pattern.compile("[A-Z_]{1,40}");

    private AuditLogGrpcMapper() {}

    public static AuditLogQuery toQuery(ListAuditLogRequest request) {
        var errors = new ValidationErrors();
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        UUID actor = parseUuid(request.getActorUserId(), errors);
        String type = parseCode(request.getDocumentType(), "documentType", errors);
        String action = parseCode(request.getAction(), "action", errors);
        String document = request.getDocumentId().isBlank() ? null : request.getDocumentId();
        if (document != null && document.length() > DocumentAuditedEvent.MAX_DOCUMENT_ID) {
            errors.reject("documentId", "maxCharactersExceeded(max=" + DocumentAuditedEvent.MAX_DOCUMENT_ID + ")");
        }
        // An id only identifies a document within its type.
        if (document != null && type == null) errors.reject("documentType", "required");
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        int size = request.getSize() == 0 ? AuditLogQuery.DEFAULT_SIZE : request.getSize();
        return new AuditLogQuery(PageQuery.of(request.getPage(), size), from, to, actor, type, document, action);
    }

    public static ListAuditLogResponse toResponse(Long companyId, PageResult<AuditLogEntry> page) {
        return ListAuditLogResponse.newBuilder().setCompanyId(companyId)
            .addAllEntries(page.items().stream().map(AuditLogGrpcMapper::toEntry).toList())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
                .setTotalPages(page.totalPages())).build();
    }

    private static com.sanigest.contract.company.v1.AuditLogEntry toEntry(AuditLogEntry entry) {
        var builder = com.sanigest.contract.company.v1.AuditLogEntry.newBuilder().setId(entry.id().toString())
            .setOccurredAt(CompanyInvitationGrpcMapper.toTimestamp(entry.occurredAt())).setAction(entry.action())
            .setOmittedChanges(entry.omittedChanges());
        if (entry.actorUserId() != null) builder.setActorUserId(entry.actorUserId().toString());
        if (entry.actorName() != null) builder.setActorName(entry.actorName());
        if (entry.documentType() != null) builder.setDocumentType(entry.documentType());
        if (entry.documentId() != null) builder.setDocumentId(entry.documentId());
        if (entry.documentNumber() != null) builder.setDocumentNumber(entry.documentNumber());
        if (entry.targetUserId() != null) builder.setTargetUserId(entry.targetUserId().toString());
        if (entry.targetName() != null) builder.setTargetName(entry.targetName());
        if (entry.reason() != null) builder.setReason(entry.reason());
        for (var change : entry.changes()) {
            var line = AuditLogChange.newBuilder().setField(change.field());
            if (change.before() != null) line.setBefore(change.before());
            if (change.after() != null) line.setAfter(change.after());
            builder.addChanges(line);
        }
        return builder.build();
    }

    private static LocalDate parseDate(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException exception) {
            errors.reject(field, "invalidDate");
            return null;
        }
    }

    private static UUID parseUuid(String value, ValidationErrors errors) {
        if (value.isBlank()) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            errors.reject("actorUserId", "invalidUuid");
            return null;
        }
    }

    private static String parseCode(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        if (!CODE.matcher(value).matches()) errors.reject(field, "invalidValue");
        return value;
    }
}
