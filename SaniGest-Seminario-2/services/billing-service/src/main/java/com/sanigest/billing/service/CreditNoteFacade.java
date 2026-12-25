package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.billing.dtos.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Orquesta las notas de crédito: identidad, autorización y datos de la empresa <b>fuera</b> de la transacción; después
 * delega en {@link CreditNoteService}.
 * <p>
 * <b>Permisos</b>: emitir {@code INVOICES_CANCEL} (OWNER y ADMIN); consultar {@code INVOICES_READ}; reenviar una rechazada
 * {@code INVOICES_RESEND}.
 */
@Component
public class CreditNoteFacade {

    static final String DUPLICATE_SUBMISSION = "La nota de crédito ya se está registrando; recargue la factura";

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

    /** Una clave ya usada devuelve la nota existente, sin gastar otro NCF. */
    public CreditNote create(CreateCreditNoteCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(command.companyId(), BillingPermission.INVOICES_CANCEL.name(), authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var sender = senders.get(command.companyId(), authorization);
        var issuer = new InvoiceIssuer(sender.companyName(), sender.taxId(),
            electronic.available() && sender.electronicInvoicing());
        String author = actor.displayName() == null ? ReceivableFacade.UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.create(command, issuer, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    public List<CreditNote> list(long companyId, UUID invoiceId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_READ.name(), authorization);
        return service.list(companyId, invoiceId);
    }

    public CreditNote resend(long companyId, UUID creditNoteId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_RESEND.name(), authorization);
        return service.resend(companyId, creditNoteId, calendar.today());
    }
}
