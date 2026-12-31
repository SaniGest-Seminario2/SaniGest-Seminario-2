package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.*;

import com.sanigest.billing.dtos.CashPayment;
import com.sanigest.billing.dtos.CreateCreditNoteCommand;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.exceptions.CreditNoteErrors;
import com.sanigest.billing.policy.CreditNotePolicy;
import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreditNoteLine;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

import java.util.ArrayList;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates credit notes between the gRPC contract and the domain, with the form rules of {@link InvoiceGrpcMapper}. */
@Component
public class CreditNoteGrpcMapper {

    private static final String METHOD = "PAYMENT_METHOD_";

    private final InvoiceGrpcMapper invoices;

    public CreditNoteGrpcMapper(InvoiceGrpcMapper invoices) {
        this.invoices = invoices;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}; NOT_FOUND if the invoice is not a UUID */
    public CreateCreditNoteCommand toCommand(CreateCreditNoteRequest r) {
        if (r.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID invoiceId = invoices.toInvoiceId(r.getInvoiceId());
        var errors = new ValidationErrors();
        var lines = new ArrayList<CreateCreditNoteCommand.Line>();
        for (int i = 0; i < r.getLinesCount(); i++) {
            var line = r.getLines(i);
            lines.add(new CreateCreditNoteCommand.Line(line.getLine(),
                decimal(line.getQuantity(), "lines[" + i + "].quantity", errors),
                SerialNumbers.parse(line.getSerialsList(), "lines[" + i + "].serials", errors)));
        }
        var command = new CreateCreditNoteCommand(r.getCompanyId(), invoiceId, r.getInvoiceVersion(), text(r.getReason()),
            r.getRestock(), lines,
            new CashPayment(toDomain(PaymentMethod.class, r.getRefundMethod(), METHOD, null, "refundMethod", errors),
                uuid(r.getRefundAccountId(), "refundAccount", errors), text(r.getRefundReference())),
            uuid(r.getIdempotencyKey(), "idempotencyKey", errors));
        CreditNotePolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public UUID toCreditNoteId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, CreditNoteErrors.NOT_FOUND);
        return id;
    }

    /** @param electronic its submission to the DGII; {@code null} if it is not electronic */
    public com.sanigest.contract.billing.v1.CreditNote toResponse(CreditNote n, ElectronicInvoice electronic) {
        var builder = com.sanigest.contract.billing.v1.CreditNote.newBuilder()
            .setId(n.getId().toString())
            .setNumber(n.getNumber())
            .setNcf(n.getNcf())
            .setInvoiceId(n.getInvoiceId().toString())
            .setInvoiceNumber(n.getInvoiceNumber())
            .setInvoiceNcf(n.getInvoiceNcf())
            .setCustomerName(n.getCustomerName())
            .setCustomerTaxId(orEmpty(n.getCustomerTaxId()))
            .setIssuerName(n.getIssuerName())
            .setIssuerTaxId(n.getIssuerTaxId())
            .setIssueDate(n.getIssueDate().toString())
            .setReason(n.getReason())
            .setRestocked(n.isRestocked())
            .setSubtotal(money(n.getSubtotal()))
            .setDiscount(money(n.getDiscount()))
            .setItbis(money(n.getItbis()))
            .setTaxes(taxes(n.getTaxes()))
            .setTotal(money(n.getTotal()))
            .setRefunded(money(n.getRefunded()))
            .setRefundAccountId(n.getRefundAccountId() == null ? "" : n.getRefundAccountId().toString())
            .setRefundReference(orEmpty(n.getRefundReference()))
            .setCreatedBy(n.getCreatedByName())
            .setCreatedAt(timestamp(n.getCreatedAt()))
            .setItbisExcluded(n.isItbisExcluded());
        if (n.getIssuerDetails() != null) builder.setIssuer(InvoiceGrpcMapper.issuer(n.getIssuerDetails()));
        if (n.getRefundMethod() != null) {
            builder.setRefundMethod(proto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD, n.getRefundMethod()));
        }
        n.getLines().forEach(l -> builder.addLines(CreditNoteLine.newBuilder().setLine(l.getInvoiceLine())
            .setCredited(line(l.getCredited()))));
        if (electronic != null) builder.setElectronic(electronic(electronic));
        return builder.build();
    }

    private static String text(String value) {
        return value.isBlank() ? null : value.strip();
    }
}
