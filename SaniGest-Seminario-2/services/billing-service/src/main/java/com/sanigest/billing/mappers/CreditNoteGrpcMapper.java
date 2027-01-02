package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.*;

import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.CreditNoteErrors;
import com.sanigest.billing.policy.CreditNotePolicy;
import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreditNoteLine;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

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
    public CreateCreditNoteCommand toCommand(CreateCreditNoteRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID invoiceId = invoices.toInvoiceId(request.getInvoiceId());
        var errors = new ValidationErrors();
        var lines = new ArrayList<CreateCreditNoteCommand.Line>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            lines.add(new CreateCreditNoteCommand.Line(line.getLine(),
                parseDecimal(line.getQuantity(), "lines[" + i + "].quantity", errors),
                SerialNumbers.parse(line.getSerialsList(), "lines[" + i + "].serials", errors)));
        }
        var command = new CreateCreditNoteCommand(request.getCompanyId(), invoiceId, request.getInvoiceVersion(),
            blankToNull(request.getReason()),
            request.getRestock(), lines,
            new CashPayment(toDomain(PaymentMethod.class, request.getRefundMethod(), METHOD, null, "refundMethod",
                errors),
                parseUuid(request.getRefundAccountId(), "refundAccount", errors),
                blankToNull(request.getRefundReference())),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors));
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
    public com.sanigest.contract.billing.v1.CreditNote toResponse(CreditNote creditNote, ElectronicInvoice electronic) {
        var builder = com.sanigest.contract.billing.v1.CreditNote.newBuilder()
            .setId(creditNote.getId().toString())
            .setNumber(creditNote.getNumber())
            .setNcf(creditNote.getNcf())
            .setInvoiceId(creditNote.getInvoiceId().toString())
            .setInvoiceNumber(creditNote.getInvoiceNumber())
            .setInvoiceNcf(creditNote.getInvoiceNcf())
            .setCustomerName(creditNote.getCustomerName())
            .setCustomerTaxId(orEmpty(creditNote.getCustomerTaxId()))
            .setIssuerName(creditNote.getIssuerName())
            .setIssuerTaxId(creditNote.getIssuerTaxId())
            .setIssueDate(creditNote.getIssueDate().toString())
            .setReason(creditNote.getReason())
            .setRestocked(creditNote.isRestocked())
            .setSubtotal(formatMoney(creditNote.getSubtotal()))
            .setDiscount(formatMoney(creditNote.getDiscount()))
            .setItbis(formatMoney(creditNote.getItbis()))
            .setTaxes(toTaxes(creditNote.getTaxes()))
            .setTotal(formatMoney(creditNote.getTotal()))
            .setRefunded(formatMoney(creditNote.getRefunded()))
            .setRefundAccountId(creditNote.getRefundAccountId() == null ? "" : creditNote.getRefundAccountId()
                .toString())
            .setRefundReference(orEmpty(creditNote.getRefundReference()))
            .setCreatedBy(creditNote.getCreatedByName())
            .setCreatedAt(toTimestamp(creditNote.getCreatedAt()))
            .setItbisExcluded(creditNote.isItbisExcluded());
        if (creditNote.getIssuerDetails() != null) builder.setIssuer(InvoiceGrpcMapper.toIssuer(creditNote.getIssuerDetails()));
        if (creditNote.getRefundMethod() != null) {
            builder.setRefundMethod(toProto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD,
                creditNote.getRefundMethod()));
        }
        creditNote.getLines().forEach(creditNoteLine -> builder.addLines(CreditNoteLine.newBuilder()
            .setLine(creditNoteLine.getInvoiceLine())
            .setCredited(toLine(creditNoteLine.getCredited()))));
        if (electronic != null) builder.setElectronic(toElectronic(electronic));
        return builder.build();
    }

    private static String blankToNull(String value) {
        return value.isBlank() ? null : value.strip();
    }
}
