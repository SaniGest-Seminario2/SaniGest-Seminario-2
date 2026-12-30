package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.money;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.orEmpty;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.proto;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.quantity;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.throwIfInvalid;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.timestamp;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toDomain;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.uuid;
import static com.sanigest.purchasing.utils.Texts.blankToNull;

import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.PageInfo;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulateReceivedInvoiceRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.config.ElectronicReception;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.ReceivedInvoiceView;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.ReceivedInvoiceStatus;
import com.sanigest.purchasing.enums.SimulatedInvoiceKind;
import com.sanigest.purchasing.service.ReceivedInvoiceService;
import com.sanigest.validation.ValidationErrors;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the received invoices gRPC contract and the domain, with the rules of {@link PurchaseGrpcMapper}. */
@Component
public class ReceivedInvoiceGrpcMapper {

    private static final String STATUS = "RECEIVED_INVOICE_STATUS_";

    public ReceivedInvoiceQuery toQuery(ListReceivedInvoicesRequest request) {
        requireCompany(request.getCompanyId());
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > PayableGrpcMapper.MAX_PAGE) {
            errors.reject("page", "Debe estar entre 0 y " + PayableGrpcMapper.MAX_PAGE);
        }
        int size = request.getSize() == 0 ? PayableGrpcMapper.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > PayableGrpcMapper.MAX_SIZE) {
            errors.reject("size", "Debe estar entre 1 y " + PayableGrpcMapper.MAX_SIZE);
        }
        String text = request.getQuery().strip();
        if (text.length() > PayableGrpcMapper.MAX_TEXT) {
            errors.reject("query", "Debe tener como máximo " + PayableGrpcMapper.MAX_TEXT + " caracteres");
        }
        var status = toDomain(ReceivedInvoiceStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new ReceivedInvoiceQuery(request.getCompanyId(), request.getPage(), size, text, status);
    }

    /** @throws ServiceException NOT_FOUND if it is not a UUID */
    public UUID toId(long companyId, String value) {
        requireCompany(companyId);
        var errors = new ValidationErrors();
        UUID id = uuid(value, "id", errors);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, ReceivedInvoiceService.NOT_FOUND);
        return id;
    }

    /** Reason for the rejection; {@code null} if it is approved. */
    public String toRejection(RespondReceivedInvoiceRequest request) {
        var errors = new ValidationErrors();
        var decision = toDomain(ReceivedInvoiceStatus.class, request.getDecision(), STATUS, null, "decision", errors);
        String reason = blankToNull(request.getReason());
        if (!errors.hasErrors() && (decision == null || decision == ReceivedInvoiceStatus.PENDING)) {
            errors.reject("decision", "Valores: APPROVED, REJECTED");
        }
        if (decision == ReceivedInvoiceStatus.REJECTED) {
            if (reason == null) errors.reject("reason", "Es obligatorio al rechazar");
            else if (reason.length() > ReceivedInvoice.MAX_REASON) {
                errors.reject("reason", "Debe tener como máximo " + ReceivedInvoice.MAX_REASON + " caracteres");
            }
        } else if (decision == ReceivedInvoiceStatus.APPROVED && reason != null) {
            errors.reject("reason", "Solo se admite al rechazar");
        }
        throwIfInvalid(errors);
        return reason;
    }

    /** {@code null}: an issuer that is not registered. */
    public UUID toSupplierId(SimulateReceivedInvoiceRequest request) {
        requireCompany(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID id = uuid(request.getSupplierId(), "supplierId", errors);
        throwIfInvalid(errors);
        return id;
    }

    public SimulatedInvoiceKind toKind(SimulateReceivedInvoiceRequest request) {
        var errors = new ValidationErrors();
        var kind = toDomain(SimulatedInvoiceKind.class, request.getKind(), "SIMULATED_INVOICE_KIND_",
            SimulatedInvoiceKind.SUPPLIES, "kind", errors);
        throwIfInvalid(errors);
        return kind;
    }

    /** Without lines: they are lazy and the list does not show them. */
    public ReceivedInvoiceResponse toSummary(ReceivedInvoiceView view) {
        return builder(view).build();
    }

    public ReceivedInvoiceResponse toResponse(ReceivedInvoiceView view) {
        var builder = builder(view);
        view.invoice().getLines().forEach(l -> builder.addLines(line(l)));
        return builder.build();
    }

    public ListReceivedInvoicesResponse toListResponse(PageResult<ReceivedInvoiceResponse> page, ElectronicReception reception) {
        return ListReceivedInvoicesResponse.newBuilder()
            .addAllInvoices(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setAvailable(reception.available())
            .setSimulated(reception.simulated())
            .build();
    }

    private static ReceivedInvoiceResponse.Builder builder(ReceivedInvoiceView view) {
        var r = view.invoice();
        var builder = ReceivedInvoiceResponse.newBuilder()
            .setId(r.getId().toString())
            .setIssuerTaxId(r.getIssuerTaxId())
            .setIssuerName(r.getIssuerName())
            .setNcf(r.getNcf())
            .setIssueDate(r.getIssueDate().toString())
            .setPaymentCondition(proto(com.sanigest.contract.purchasing.v1.PaymentCondition.class, "PAYMENT_CONDITION_",
                r.getPaymentCondition()))
            .setDueDate(r.getDueDate() == null ? "" : r.getDueDate().toString())
            .setSubtotal(money(r.getSubtotal()))
            .setDiscount(money(r.getDiscount()))
            .setItbis(money(r.getItbis()))
            .setTaxes(PurchaseGrpcMapper.toProto(r.getTaxes()))
            .setTotal(money(r.getTotal()))
            .setReceivedAt(timestamp(r.getReceivedAt()))
            .setStatus(proto(com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus.class, STATUS, r.getStatus()))
            .setReason(orEmpty(r.getReason()))
            .setRespondedBy(orEmpty(r.getRespondedByName()))
            .setResponseSent(r.getResponseSentAt() != null)
            .setSupplierId(view.supplierId() == null ? "" : view.supplierId().toString());
        if (r.getRespondedAt() != null) builder.setRespondedAt(timestamp(r.getRespondedAt()));
        if (view.purchase() != null) {
            builder.setPurchaseId(view.purchase().id().toString()).setPurchaseNumber(view.purchase().number());
        }
        return builder;
    }

    private static com.sanigest.contract.purchasing.v1.ReceivedInvoiceLine line(ReceivedInvoiceLine l) {
        return com.sanigest.contract.purchasing.v1.ReceivedInvoiceLine.newBuilder()
            .setDescription(l.getDescription())
            .setQuantity(quantity(l.getQuantity()))
            .setUnitPrice(money(l.getUnitPrice()))
            .setDiscountPercent(money(l.getDiscountPercent()))
            .setItbisRate(money(l.getItbisRate()))
            .setTotal(money(l.getTotal()))
            .build();
    }

    private static void requireCompany(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
    }
}
