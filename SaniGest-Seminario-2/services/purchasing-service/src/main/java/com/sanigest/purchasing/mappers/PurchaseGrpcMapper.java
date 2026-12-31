package com.sanigest.purchasing.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.Expense;
import com.sanigest.contract.purchasing.v1.ExpenseInput;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesResponse;
import com.sanigest.contract.purchasing.v1.PageInfo;
import com.sanigest.contract.purchasing.v1.PurchaseInput;
import com.sanigest.contract.purchasing.v1.PurchaseLineInput;
import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseResponse;
import com.sanigest.contract.purchasing.v1.PurchaseSummary;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.WithholdingInput;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CashPayment;
import com.sanigest.purchasing.dtos.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.ExpenseCommand;
import com.sanigest.contract.purchasing.v1.Reception;
import com.sanigest.contract.purchasing.v1.ReceptionLine;
import com.sanigest.contract.purchasing.v1.ReceptionProduct;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.RegisterSupplierNoteRequest;
import com.sanigest.contract.purchasing.v1.ReturnableProduct;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchaseReceptions;
import com.sanigest.purchasing.dtos.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.ReceptionResult;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.SupplierNotes;
import com.sanigest.purchasing.dtos.WithholdingCommand;
import com.sanigest.purchasing.entity.AddedTaxes;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.PurchaseReceptionLine;
import com.sanigest.purchasing.entity.PurchaseTaxes;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.exceptions.ReceptionErrors;
import com.sanigest.purchasing.policy.ReceptionPolicy;
import com.sanigest.purchasing.policy.SupplierNotePolicy;
import com.sanigest.purchasing.dtos.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.PurchasePage;
import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.PurchaseTotals;
import com.sanigest.purchasing.dtos.UpdatePurchaseCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseLine;
import com.sanigest.purchasing.enums.AssetCategory;
import com.sanigest.purchasing.enums.CostType;
import com.sanigest.purchasing.enums.ExpenseCategory;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PurchaseListStatus;
import com.sanigest.purchasing.enums.PurchaseSort;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceiptType;
import com.sanigest.purchasing.enums.ReceptionStatus;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;
import com.sanigest.purchasing.enums.WithholdingConcept;
import com.sanigest.purchasing.policy.PurchasePolicy;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import static com.sanigest.purchasing.utils.Texts.blankToNull;

/**
 * Translates between the gRPC contract and the domain. It parses the <b>form</b> (UUID, YYYY-MM-DD dates, decimals
 * without sign or exponent, enums) and then applies {@link PurchasePolicy}; it answers a single INVALID_ARGUMENT with
 * all the errors ({@code campo: mensaje; ...}, paths like {@code lines[0].quantity}). An {@code UNSPECIFIED} enum is
 * "no value"; an unknown one, an error.
 */
@Component
public class PurchaseGrpcMapper {

    static final String CONCEPT = "WITHHOLDING_CONCEPT_";
    static final String METHOD = "SUPPLIER_PAYMENT_METHOD_";
    private static final String COST_TYPE = "COST_TYPE_";
    private static final String NOTE_KIND = "SUPPLIER_NOTE_KIND_";
    /** Without sign or exponent; the number of decimals and the ranges are validated by {@link PurchasePolicy}. */
    private static final Pattern DECIMAL = Pattern.compile("^\\d{1,18}(\\.\\d{1,10})?$");
    static final String INVALID_UUID = "invalidUuid";
    static final String INVALID_DATE = "invalidDate";
    static final String INVALID_DECIMAL = "mustBeDecimal";

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public CreatePurchaseCommand toCommand(CreatePurchaseRequest request) {
        var errors = new ValidationErrors();
        var values = toValues(request.getPurchase(), errors);
        UUID key = uuid(request.getIdempotencyKey(), "idempotencyKey", errors);
        if (key == null) errors.reject("idempotencyKey", "required");
        throwIfInvalid(errors);
        return new CreatePurchaseCommand(values, key);
    }

    /**
     * Same fields and rules as creation.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}; NOT_FOUND if the id is not a
     * UUID
     */
    public UpdatePurchaseCommand toCommand(UpdatePurchaseRequest request) {
        UUID id = toPurchaseId(request.getPurchaseId());
        var errors = new ValidationErrors();
        var values = toValues(request.getPurchase(), errors);
        if (request.getVersion() < 0) errors.reject("version", "notNegativeFeminine");
        throwIfInvalid(errors);
        return new UpdatePurchaseCommand(id, request.getVersion(), values);
    }

    /**
     * An id that is not a UUID identifies no document: NOT_FOUND, like any other nonexistent one. The canonical
     * 36-character form is required ({@code UUID.fromString} accepts abbreviated forms).
     */
    public UUID toPurchaseId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, PurchaseErrors.NOT_FOUND);
        return id;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public PurchaseQuery toQuery(ListPurchasesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > PurchaseQuery.MAX_PAGE) {
            errors.reject("page", "between(min=0|max=" + PurchaseQuery.MAX_PAGE + ")");
        }
        int size = request.getSize() == 0 ? PurchaseQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > PurchaseQuery.MAX_SIZE) {
            errors.reject("size", "between(min=1|max=" + PurchaseQuery.MAX_SIZE + ")");
        }
        String text = request.getQuery().strip();
        if (text.length() > PurchaseQuery.MAX_TEXT) {
            errors.reject("query", "maxCharacters(max=" + PurchaseQuery.MAX_TEXT + ")");
        }
        LocalDate from = date(request.getFrom(), "from", errors);
        LocalDate to = date(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) {
            errors.reject("from", "fromAfterTo");
        }
        var query = new PurchaseQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(PurchaseType.class, request.getType(), "PURCHASE_TYPE_", null, "type", errors),
            toDomain(PurchaseListStatus.class, request.getStatus(), "PURCHASE_LIST_STATUS_", null, "status", errors),
            from, to,
            toDomain(PurchaseSort.class, request.getSort(), "PURCHASE_SORT_", PurchaseSort.DOCUMENT_DATE_DESC, "sort",
                errors),
            null);
        throwIfInvalid(errors);
        return query;
    }

    private PurchaseCommand toValues(PurchaseInput p, ValidationErrors errors) {
        if (p.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var lines = new ArrayList<PurchaseLineCommand>();
        for (int i = 0; i < p.getLinesCount(); i++) {
            lines.add(line(p.getLines(i), "lines[" + i + "].", errors));
        }
        String ncf = blankToNull(p.getNcf());
        var values = new PurchaseCommand(
            p.getCompanyId(),
            toDomain(PurchaseType.class, p.getType(), "PURCHASE_TYPE_", null, "type", errors),
            uuid(p.getSupplierId(), "supplierId", errors),
            date(p.getDocumentDate(), "documentDate", errors),
            blankToNull(p.getSupplierInvoiceNumber()),
            toDomain(ReceiptType.class, p.getReceiptType(), "RECEIPT_TYPE_", null, "receiptType", errors),
            ncf == null ? null : ncf.toUpperCase(Locale.ROOT),
            toDomain(PaymentCondition.class, p.getPaymentCondition(), "PAYMENT_CONDITION_", null, "paymentCondition",
                errors),
            date(p.getDueDate(), "dueDate", errors),
            blankToNull(p.getNotes()),
            toDomain(PurchaseStatus.class, p.getStatus(), "PURCHASE_STATUS_", null, "status", errors),
            lines,
            toDomain(ReceptionStatus.class, p.getReceptionStatus(), "RECEPTION_STATUS_", null, "receptionStatus",
                errors),
            blankToNull(p.getWarehouse()),
            toDomain(AssetCategory.class, p.getAssetCategory(), "ASSET_CATEGORY_", null, "assetCategory", errors),
            p.hasExpense() ? expense(p.getExpense(), errors) : null,
            new CashPayment(
                toDomain(SupplierPaymentMethod.class, p.getPaymentMethod(), METHOD, null, "paymentMethod", errors),
                uuid(p.getPaymentAccountId(), "paymentAccount", errors),
                blankToNull(p.getPaymentReference())),
            toDomain(CostType.class, p.getCostType(), COST_TYPE, null, "costType", errors),
            decimal(p.getServicesAmount(), "servicesAmount", errors),
            withholding(p.getWithholding(), errors),
            taxes(p.getTaxes(), errors),
            uuid(p.getWarehouseId(), "warehouseId", errors));
        PurchasePolicy.validate(values, errors);
        return values;
    }

    /** What is absent is zero. */
    private static PurchaseTaxes taxes(com.sanigest.contract.purchasing.v1.PurchaseTaxes t, ValidationErrors errors) {
        return new PurchaseTaxes(
            decimal(t.getSelectiveTax(), "taxes.selectiveTax", errors),
            decimal(t.getOtherTaxes(), "taxes.otherTaxes", errors),
            decimal(t.getLegalTip(), "taxes.legalTip", errors),
            decimal(t.getItbisToCost(), "taxes.itbisToCost", errors),
            decimal(t.getItbisProportional(), "taxes.itbisProportional", errors));
    }

    private static AddedTaxes addedTaxes(com.sanigest.contract.purchasing.v1.AddedTaxes t, ValidationErrors errors) {
        return new AddedTaxes(
            decimal(t.getSelectiveTax(), "taxes.selectiveTax", errors),
            decimal(t.getOtherTaxes(), "taxes.otherTaxes", errors),
            decimal(t.getLegalTip(), "taxes.legalTip", errors));
    }

    static com.sanigest.contract.purchasing.v1.AddedTaxes toProto(AddedTaxes t) {
        return com.sanigest.contract.purchasing.v1.AddedTaxes.newBuilder().setSelectiveTax(money(t.selectiveTax()))
            .setOtherTaxes(money(t.otherTaxes())).setLegalTip(money(t.legalTip())).build();
    }

    static com.sanigest.contract.purchasing.v1.PurchaseTaxes toProto(PurchaseTaxes t) {
        return com.sanigest.contract.purchasing.v1.PurchaseTaxes.newBuilder()
            .setSelectiveTax(money(t.selectiveTax())).setOtherTaxes(money(t.otherTaxes())).setLegalTip(money(t.legalTip()))
            .setItbisToCost(money(t.itbisToCost())).setItbisProportional(money(t.itbisProportional())).build();
    }

    /** Absent: {@link WithholdingCommand#NONE}. */
    static WithholdingCommand withholding(WithholdingInput w, ValidationErrors errors) {
        return new WithholdingCommand(
            toDomain(WithholdingConcept.class, w.getIsrConcept(), CONCEPT, null, "withholding.isrConcept", errors),
            decimal(w.getIsrBase(), "withholding.isrBase", errors),
            toDomain(WithholdingConcept.class, w.getItbisConcept(), CONCEPT, null, "withholding.itbisConcept", errors),
            decimal(w.getItbisBase(), "withholding.itbisBase", errors));
    }

    private static PurchaseLineCommand line(PurchaseLineInput line, String path, ValidationErrors errors) {
        BigDecimal discount = decimal(line.getDiscountPercent(), path + "discountPercent", errors);
        return new PurchaseLineCommand(
            uuid(line.getProductId(), path + "productId", errors),
            blankToNull(line.getDescription()),
            decimal(line.getQuantity(), path + "quantity", errors),
            decimal(line.getUnitCost(), path + "unitCost", errors),
            // Without a discount it is 0, unless the value sent is invalid (already reported).
            discount == null && line.getDiscountPercent().isBlank() ? BigDecimal.ZERO : discount,
            decimal(line.getItbisRate(), path + "itbisRate", errors));
    }

    private static ExpenseCommand expense(ExpenseInput expense, ValidationErrors errors) {
        return new ExpenseCommand(
            toDomain(ExpenseCategory.class, expense.getCategory(), "EXPENSE_CATEGORY_", null, "expense.category",
                errors),
            blankToNull(expense.getConcept()),
            decimal(expense.getAmount(), "expense.amount", errors),
            decimal(expense.getItbisRate(), "expense.itbisRate", errors));
    }

    public PurchaseResponse toResponse(Purchase p) {
        var builder = PurchaseResponse.newBuilder()
            .setId(p.getId().toString())
            .setCompanyId(p.getCompanyId())
            .setNumber(p.getNumber())
            .setType(proto(com.sanigest.contract.purchasing.v1.PurchaseType.class, "PURCHASE_TYPE_", p.getType()))
            .setStatus(proto(com.sanigest.contract.purchasing.v1.PurchaseStatus.class, "PURCHASE_STATUS_",
                p.getStatus()))
            .setSupplierId(p.getSupplierId().toString())
            .setSupplierName(p.getSupplierName())
            .setDocumentDate(p.getDocumentDate().toString())
            .setSupplierInvoiceNumber(orEmpty(p.getSupplierInvoiceNumber()))
            .setReceiptType(proto(com.sanigest.contract.purchasing.v1.ReceiptType.class, "RECEIPT_TYPE_",
                p.getReceiptType()))
            .setNcf(orEmpty(p.getNcf()))
            .setPaymentCondition(proto(com.sanigest.contract.purchasing.v1.PaymentCondition.class,
                "PAYMENT_CONDITION_", p.getPaymentCondition()))
            .setDueDate(p.getDueDate() == null ? "" : p.getDueDate().toString())
            .setNotes(orEmpty(p.getNotes()))
            .setPaymentAccountId(p.getPaymentAccountId() == null ? "" : p.getPaymentAccountId().toString())
            .setPaymentReference(orEmpty(p.getPaymentReference()))
            .setWarehouse(orEmpty(p.getWarehouse()))
            .setWarehouseId(orEmpty(p.getWarehouseId()))
            .setCostType(proto(com.sanigest.contract.purchasing.v1.CostType.class, COST_TYPE, p.getCostType()))
            .setGoodsAmount(money(p.getGoodsAmount()))
            .setServicesAmount(money(p.getServicesAmount()))
            .setSubtotal(money(p.getSubtotal()))
            .setDiscount(money(p.getDiscount()))
            .setItbis(money(p.getItbis()))
            .setTotal(money(p.getTotal()))
            .setCredited(money(p.getCredited()))
            .setDebited(money(p.getDebited()))
            .setIsrWithheld(money(p.getIsrWithheld()))
            .setItbisWithheld(money(p.getItbisWithheld()))
            .setTaxes(toProto(p.getTaxes()))
            .setBalance(money(p.getBalance()))
            .setPaymentStatus(paymentStatus(p))
            .setCreatedBy(p.getCreatedBy().toString())
            .setVersion(p.getVersion());
        if (p.getPaymentMethod() != null) {
            builder.setPaymentMethod(proto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD,
                p.getPaymentMethod()));
        }
        if (p.getReceptionStatus() != null) {
            builder.setReceptionStatus(proto(com.sanigest.contract.purchasing.v1.ReceptionStatus.class,
                "RECEPTION_STATUS_", p.getReceptionStatus()));
        }
        if (p.getAssetCategory() != null) {
            builder.setAssetCategory(proto(com.sanigest.contract.purchasing.v1.AssetCategory.class, "ASSET_CATEGORY_",
                p.getAssetCategory()));
        }
        for (PurchaseLine line : p.getLines()) {
            builder.addLines(com.sanigest.contract.purchasing.v1.PurchaseLine.newBuilder()
                .setProductId(line.getProductId() == null ? "" : line.getProductId().toString())
                .setProductName(orEmpty(line.getProductName()))
                .setDescription(orEmpty(line.getDescription()))
                .setQuantity(quantity(line.getQuantity()))
                .setUnitCost(money(line.getUnitCost()))
                .setDiscountPercent(money(line.getDiscountPercent()))
                .setItbisRate(money(line.getItbisRate()))
                .setSubtotal(money(line.getSubtotal()))
                .setDiscount(money(line.getDiscount()))
                .setItbis(money(line.getItbis()))
                .setTotal(money(line.getTotal())));
        }
        if (p.getType() == PurchaseType.EXPENSE) {
            builder.setExpense(Expense.newBuilder()
                .setCategory(proto(com.sanigest.contract.purchasing.v1.ExpenseCategory.class, "EXPENSE_CATEGORY_",
                    p.getExpenseCategory()))
                .setConcept(p.getExpenseConcept())
                .setAmount(money(p.getExpenseAmount()))
                .setItbisRate(money(p.getExpenseItbisRate()))
                .setItbis(money(p.getItbis()))
                .setTotal(money(p.getTotal())));
        }
        if (p.getCreatedAt() != null) builder.setCreatedAt(timestamp(p.getCreatedAt()));
        if (p.getUpdatedAt() != null) builder.setUpdatedAt(timestamp(p.getUpdatedAt()));
        return builder.build();
    }

    public PurchaseSummary toSummary(Purchase p) {
        return PurchaseSummary.newBuilder()
            .setId(p.getId().toString())
            .setNumber(p.getNumber())
            .setConcept(p.getConcept())
            .setLineCount(p.getLineCount())
            .setSupplierId(p.getSupplierId().toString())
            .setSupplierName(p.getSupplierName())
            .setDocumentDate(p.getDocumentDate().toString())
            .setType(proto(com.sanigest.contract.purchasing.v1.PurchaseType.class, "PURCHASE_TYPE_", p.getType()))
            .setTotal(money(p.getTotal()))
            .setCredited(money(p.getCredited()))
            .setDebited(money(p.getDebited()))
            .setBalance(money(p.getBalance()))
            .setPaymentStatus(paymentStatus(p))
            .setStatus(proto(com.sanigest.contract.purchasing.v1.PurchaseStatus.class, "PURCHASE_STATUS_",
                p.getStatus()))
            .build();
    }

    public ListPurchasesResponse toListResponse(PurchasePage<PurchaseSummary> result) {
        var page = result.page();
        PurchaseTotals totals = result.totals();
        return ListPurchasesResponse.newBuilder()
            .addAllPurchases(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.purchasing.v1.PurchaseTotals.newBuilder()
                .setPurchases(money(totals.purchases()))
                .setExpenses(money(totals.expenses()))
                .setAssets(money(totals.assets()))
                .setOutstanding(money(totals.outstanding()))
                .setPaid(money(totals.paid()))
                .setTotal(money(totals.total())))
            .build();
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RegisterReceptionCommand toCommand(RegisterReceptionRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID purchaseId = toReceivablePurchaseId(request.getPurchaseId());
        var errors = new ValidationErrors();
        var lines = new ArrayList<ReceptionLineCommand>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            String path = "lines[" + i + "].";
            String lot = blankToNull(line.getLot());
            // The same lot is written in uppercase or lowercase, depending on who reads the label.
            lines.add(new ReceptionLineCommand(uuid(line.getProductId(), path + "productId", errors),
                decimal(line.getQuantity(), path + "quantity", errors), lot == null ? null : lot.toUpperCase(Locale.ROOT),
                date(line.getExpiresOn(), path + "expiresOn", errors),
                SerialNumbers.parse(line.getSerialsList(), path + "serials", errors)));
        }
        var command = new RegisterReceptionCommand(request.getCompanyId(), purchaseId,
            date(request.getReceptionDate(), "receptionDate", errors), blankToNull(request.getNotes()), lines,
            request.getPurchaseVersion(), uuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            uuid(request.getWarehouseId(), "warehouseId", errors));
        ReceptionPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public UUID toReceivablePurchaseId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, ReceptionErrors.NOT_FOUND);
        return id;
    }

    public RegisterReceptionResponse toResponse(ReceptionResult result) {
        return RegisterReceptionResponse.newBuilder().setReception(reception(result.reception()))
            .setDetail(toResponse(result.detail())).build();
    }

    public com.sanigest.contract.purchasing.v1.PurchaseReceptions toResponse(PurchaseReceptions detail) {
        var builder = com.sanigest.contract.purchasing.v1.PurchaseReceptions.newBuilder()
            .setPurchaseId(detail.purchaseId().toString())
            .setReceptionStatus(proto(com.sanigest.contract.purchasing.v1.ReceptionStatus.class, "RECEPTION_STATUS_",
                detail.status()))
            .setPurchaseVersion(detail.purchaseVersion());
        detail.products().forEach(p -> builder.addProducts(ReceptionProduct.newBuilder()
            .setProductId(p.productId().toString())
            .setProductName(p.productName())
            .setOrdered(quantity(p.ordered()))
            .setReceived(quantity(p.received()))
            .setPending(quantity(p.pending()))));
        detail.receptions().forEach(r -> builder.addReceptions(reception(r)));
        return builder.build();
    }

    private static ReceptionLine.Builder line(PurchaseReceptionLine line) {
        return ReceptionLine.newBuilder()
            .setProductId(line.getProductId().toString())
            .setProductName(line.getProductName())
            .setQuantity(quantity(line.getQuantity()))
            .setLot(orEmpty(line.getLot()))
            .addAllSerials(line.getSerials())
            .setExpiresOn(line.getExpiresOn() == null ? "" : line.getExpiresOn().toString());
    }

    private static Reception reception(PurchaseReception r) {
        var builder = Reception.newBuilder()
            .setId(r.getId().toString())
            .setNumber(r.getNumber())
            .setReceptionDate(r.getReceptionDate().toString())
            .setNotes(orEmpty(r.getNotes()))
            .setWarehouseId(orEmpty(r.getWarehouseId()))
            .setCreatedBy(r.getCreatedByName());
        r.getLines().forEach(line -> builder.addLines(line(line)));
        if (r.getCreatedAt() != null) builder.setCreatedAt(timestamp(r.getCreatedAt()));
        return builder.build();
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RegisterSupplierNoteCommand toCommand(RegisterSupplierNoteRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID purchaseId = toPurchaseId(request.getPurchaseId());
        var errors = new ValidationErrors();
        var returned = new ArrayList<ReceptionLineCommand>();
        for (int i = 0; i < request.getReturnedCount(); i++) {
            var line = request.getReturned(i);
            String path = "returned[" + i + "].";
            returned.add(new ReceptionLineCommand(uuid(line.getProductId(), path + "productId", errors),
                decimal(line.getQuantity(), path + "quantity", errors), null, null,
                SerialNumbers.parse(line.getSerialsList(), path + "serials", errors)));
        }
        String ncf = blankToNull(request.getNcf());
        var command = new RegisterSupplierNoteCommand(request.getCompanyId(), purchaseId, request.getPurchaseVersion(),
            toDomain(SupplierNoteKind.class, request.getKind(), NOTE_KIND, null, "kind", errors),
            ncf == null ? null : ncf.toUpperCase(Locale.ROOT),
            date(request.getNoteDate(), "noteDate", errors),
            blankToNull(request.getReason()),
            zeroIfBlank(request.getGoodsAmount(), "goodsAmount", errors),
            zeroIfBlank(request.getServicesAmount(), "servicesAmount", errors),
            zeroIfBlank(request.getItbis(), "itbis", errors),
            addedTaxes(request.getTaxes(), errors),
            returned,
            new CashPayment(
                toDomain(SupplierPaymentMethod.class, request.getPaymentMethod(), METHOD, null, "paymentMethod", errors),
                uuid(request.getPaymentAccountId(), "paymentAccount", errors),
                blankToNull(request.getPaymentReference())),
            uuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            uuid(request.getWarehouseId(), "warehouseId", errors), false);
        SupplierNotePolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    private static BigDecimal zeroIfBlank(String value, String field, ValidationErrors errors) {
        return value.isBlank() ? BigDecimal.ZERO : decimal(value, field, errors);
    }

    public com.sanigest.contract.purchasing.v1.SupplierNotes toResponse(SupplierNotes detail) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierNotes.newBuilder()
            .setPurchaseId(detail.purchaseId().toString())
            .setPurchaseVersion(detail.purchaseVersion());
        detail.notes().forEach(n -> builder.addNotes(toResponse(n)));
        detail.returnable().forEach(p -> builder.addReturnable(ReturnableProduct.newBuilder()
            .setProductId(p.productId().toString())
            .setProductName(p.productName())
            .setQuantity(quantity(p.quantity())).addAllSerials(p.serials())));
        return builder.build();
    }

    public com.sanigest.contract.purchasing.v1.SupplierNote toResponse(SupplierNote n) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierNote.newBuilder()
            .setId(n.getId().toString())
            .setNumber(n.getNumber())
            .setKind(proto(com.sanigest.contract.purchasing.v1.SupplierNoteKind.class, NOTE_KIND, n.getKind()))
            .setNcf(n.getNcf())
            .setNoteDate(n.getNoteDate().toString())
            .setReason(n.getReason())
            .setGoodsAmount(money(n.getGoodsAmount()))
            .setServicesAmount(money(n.getServicesAmount()))
            .setItbis(money(n.getItbis()))
            .setTaxes(toProto(n.getTaxes()))
            .setTotal(money(n.getTotal()))
            .setSettled(money(n.getSettled()))
            .setPaymentAccountId(n.getPaymentAccountId() == null ? "" : n.getPaymentAccountId().toString())
            .setPaymentReference(orEmpty(n.getPaymentReference()))
            .setWarehouseId(orEmpty(n.getWarehouseId()))
            .setCreatedBy(n.getCreatedByName())
            .setCreatedAt(timestamp(n.getCreatedAt()));
        if (n.getPaymentMethod() != null) {
            builder.setPaymentMethod(proto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD,
                n.getPaymentMethod()));
        }
        n.getReturned().forEach(line -> builder.addReturned(line(line)));
        return builder.build();
    }

    static PurchasePaymentStatus paymentStatus(Purchase p) {
        return p.getPaymentStatus() == null ? PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_UNSPECIFIED
            : proto(PurchasePaymentStatus.class, "PURCHASE_PAYMENT_STATUS_", p.getPaymentStatus());
    }

    private static String orEmpty(UUID value) {
        return value == null ? "" : value.toString();
    }

    static void throwIfInvalid(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Empty ⇒ {@code null}; a value that is not a canonical UUID is reported on {@code field}. */
    static UUID uuid(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        UUID id = canonicalUuid(value.strip());
        if (id == null) errors.reject(field, INVALID_UUID);
        return id;
    }

    private static UUID canonicalUuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException ignored) {
            // invalid
        }
        return null;
    }

    static LocalDate date(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            errors.reject(field, INVALID_DATE);
            return null;
        }
    }

    static BigDecimal decimal(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        if (!DECIMAL.matcher(text).matches()) {
            errors.reject(field, INVALID_DECIMAL);
            return null;
        }
        return new BigDecimal(text);
    }

    /** The contract's enums have a prefix ({@code PURCHASE_TYPE_EXPENSE}); the domain's do not. */
    static <E extends Enum<E>> E toDomain(Class<E> type, Enum<?> proto, String prefix, E fallback,
            String field, ValidationErrors errors) {
        String name = proto.name();
        if (name.equals(prefix + "UNSPECIFIED")) return fallback;
        String value = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return errors.parseEnum(type, value, field);
    }

    static <P extends Enum<P>> P proto(Class<P> type, String prefix, Enum<?> domain) {
        return Enum.valueOf(type, prefix + domain.name());
    }

    /** Money, percentages and rates: always with 2 decimals ({@code "18.00"}). */
    static String money(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }

    /** Quantity without trailing zeros ({@code "2"}, {@code "2.5"}). */
    static String quantity(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString();
    }

    static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
