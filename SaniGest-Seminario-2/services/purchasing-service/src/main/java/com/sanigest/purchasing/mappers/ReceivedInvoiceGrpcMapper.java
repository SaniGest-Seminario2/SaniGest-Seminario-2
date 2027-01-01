package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.formatMoney;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.orEmpty;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toProto;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.formatQuantity;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.throwIfInvalid;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toTimestamp;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toDomain;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.parseUuid;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.PageInfo;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulateReceivedInvoiceRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.dtos.query.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.embeddable.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.status.ReceivedInvoiceStatus;
import com.sanigest.purchasing.enums.type.SimulatedInvoiceKind;
import com.sanigest.purchasing.exceptions.ReceivedInvoiceErrors;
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
            errors.reject("page", "between(min=0|max=" + PayableGrpcMapper.MAX_PAGE + ")");
        }
        int size = request.getSize() == 0 ? PayableGrpcMapper.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > PayableGrpcMapper.MAX_SIZE) {
            errors.reject("size", "between(min=1|max=" + PayableGrpcMapper.MAX_SIZE + ")");
        }
        String text = request.getQuery().strip();
        if (text.length() > PayableGrpcMapper.MAX_TEXT) {
            errors.reject("query", "maxCharacters(max=" + PayableGrpcMapper.MAX_TEXT + ")");
        }
        var status = toDomain(ReceivedInvoiceStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new ReceivedInvoiceQuery(request.getCompanyId(), request.getPage(), size, text, status);
    }

    /** @throws ServiceException NOT_FOUND if it is not a UUID */
    public UUID toId(long companyId, String value) {
        requireCompany(companyId);
        var errors = new ValidationErrors();
        UUID id = parseUuid(value, "id", errors);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, ReceivedInvoiceErrors.NOT_FOUND);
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
            if (reason == null) errors.reject("reason", "requiredWhenRejecting");
            else if (reason.length() > ReceivedInvoice.MAX_REASON) {
                errors.reject("reason", "maxCharacters(max=" + ReceivedInvoice.MAX_REASON + ")");
            }
        } else if (decision == ReceivedInvoiceStatus.APPROVED && reason != null) {
            errors.reject("reason", "reasonOnlyWhenRejecting");
        }
        throwIfInvalid(errors);
        return reason;
    }

    /** {@code null}: an issuer that is not registered. */
    public UUID toSupplierId(SimulateReceivedInvoiceRequest request) {
        requireCompany(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID id = parseUuid(request.getSupplierId(), "supplierId", errors);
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
        return toResponseBuilder(view).build();
    }

    public ReceivedInvoiceResponse toResponse(ReceivedInvoiceView view) {
        var builder = toResponseBuilder(view);
        view.invoice().getLines().forEach(receivedInvoiceLine -> builder.addLines(toLine(receivedInvoiceLine)));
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

    private static ReceivedInvoiceResponse.Builder toResponseBuilder(ReceivedInvoiceView view) {
        var receivedInvoice = view.invoice();
        var builder = ReceivedInvoiceResponse.newBuilder()
            .setId(receivedInvoice.getId().toString())
            .setIssuerTaxId(receivedInvoice.getIssuerTaxId())
            .setIssuerName(receivedInvoice.getIssuerName())
            .setNcf(receivedInvoice.getNcf())
            .setIssueDate(receivedInvoice.getIssueDate().toString())
            .setPaymentCondition(toProto(com.sanigest.contract.purchasing.v1.PaymentCondition.class,
                "PAYMENT_CONDITION_",
                receivedInvoice.getPaymentCondition()))
            .setDueDate(receivedInvoice.getDueDate() == null ? "" : receivedInvoice.getDueDate().toString())
            .setSubtotal(formatMoney(receivedInvoice.getSubtotal()))
            .setDiscount(formatMoney(receivedInvoice.getDiscount()))
            .setItbis(formatMoney(receivedInvoice.getItbis()))
            .setTaxes(PurchaseGrpcMapper.toProto(receivedInvoice.getTaxes()))
            .setTotal(formatMoney(receivedInvoice.getTotal()))
            .setReceivedAt(toTimestamp(receivedInvoice.getReceivedAt()))
            .setStatus(toProto(com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus.class, STATUS,
                receivedInvoice.getStatus()))
            .setReason(orEmpty(receivedInvoice.getReason()))
            .setRespondedBy(orEmpty(receivedInvoice.getRespondedByName()))
            .setResponseSent(receivedInvoice.getResponseSentAt() != null)
            .setSupplierId(view.supplierId() == null ? "" : view.supplierId().toString());
        if (receivedInvoice.getRespondedAt() != null) builder.setRespondedAt(toTimestamp(receivedInvoice.getRespondedAt()));
        if (view.purchase() != null) {
            builder.setPurchaseId(view.purchase().id().toString()).setPurchaseNumber(view.purchase().number());
        }
        return builder;
    }

    private static com.sanigest.contract.purchasing.v1.ReceivedInvoiceLine toLine(ReceivedInvoiceLine receivedInvoiceLine) {
        return com.sanigest.contract.purchasing.v1.ReceivedInvoiceLine.newBuilder()
            .setDescription(receivedInvoiceLine.getDescription())
            .setQuantity(formatQuantity(receivedInvoiceLine.getQuantity()))
            .setUnitPrice(formatMoney(receivedInvoiceLine.getUnitPrice()))
            .setDiscountPercent(formatMoney(receivedInvoiceLine.getDiscountPercent()))
            .setItbisRate(formatMoney(receivedInvoiceLine.getItbisRate()))
            .setTotal(formatMoney(receivedInvoiceLine.getTotal()))
            .build();
    }

    private static void requireCompany(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
    }
}
