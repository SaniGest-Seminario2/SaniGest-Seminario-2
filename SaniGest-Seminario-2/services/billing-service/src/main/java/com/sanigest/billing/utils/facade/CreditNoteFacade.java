package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.CreditNoteErrors;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.service.CreditNoteService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Orchestrates credit notes: identity, authorization and company data <b>outside</b> the transaction; then it delegates to
 * {@link CreditNoteService}.
 * <p>
 * <b>Permissions</b>: issuing {@code INVOICES_CANCEL} (OWNER and ADMIN); querying {@code INVOICES_READ}; resending a
 * rejected one {@code INVOICES_RESEND}.
 */
@Component
public class CreditNoteFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final InvoiceSenderClient senders;
    private final CreditNoteService service;
    private final BusinessCalendar calendar;
    private final ElectronicInvoicing electronic;

    public CreditNoteFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            InvoiceSenderClient senders, CreditNoteService service, BusinessCalendar calendar,
            ElectronicInvoicing electronic) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.senders = senders;
        this.service = service;
        this.calendar = calendar;
        this.electronic = electronic;
    }

    /** An already used key returns the existing note, without spending another NCF. */
    public CreditNote create(CreateCreditNoteCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(command.companyId(), BillingPermission.INVOICES_CANCEL.name(), authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var sender = senders.get(command.companyId(), authorization);
        var issuer = sender.issuer(electronic.available());
        String author = actor.displayName();
        try {
            return service.create(command, issuer, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, CreditNoteErrors.DUPLICATE_SUBMISSION));
        }
    }

    public List<CreditNote> list(long companyId, UUID invoiceId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_READ.name(), authorization);
        return service.list(companyId, invoiceId);
    }

    public CreditNote resend(long companyId, UUID creditNoteId, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.INVOICES_RESEND.name(), authorization);
        return service.resend(companyId, creditNoteId, calendar.today(), actor.userId());
    }
}
