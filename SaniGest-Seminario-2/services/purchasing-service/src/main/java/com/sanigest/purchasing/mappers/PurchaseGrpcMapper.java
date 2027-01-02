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
import com.sanigest.contract.purchasing.v1.Reception;
import com.sanigest.contract.purchasing.v1.ReceptionLine;
import com.sanigest.contract.purchasing.v1.ReceptionProduct;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.RegisterSupplierNoteRequest;
import com.sanigest.contract.purchasing.v1.ReturnableProduct;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.WithholdingInput;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.dtos.page.PurchasePage;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.dtos.result.ReceptionResult;
import com.sanigest.purchasing.dtos.summary.PurchaseTotals;
import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.dtos.view.SupplierNotes;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.category.AssetCategory;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.filter.PurchaseListStatus;
import com.sanigest.purchasing.enums.sort.PurchaseSort;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.CostType;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.exceptions.ReceptionErrors;
import com.sanigest.purchasing.policy.PurchasePolicy;
import com.sanigest.purchasing.policy.ReceptionPolicy;
import com.sanigest.purchasing.policy.SupplierNotePolicy;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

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
        UUID key = parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors);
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
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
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

    private PurchaseCommand toValues(PurchaseInput purchaseInput, ValidationErrors errors) {
        if (purchaseInput.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var lines = new ArrayList<PurchaseLineCommand>();
        for (int i = 0; i < purchaseInput.getLinesCount(); i++) {
            lines.add(toLine(purchaseInput.getLines(i), "lines[" + i + "].", errors));
        }
        String ncf = blankToNull(purchaseInput.getNcf());
        var values = new PurchaseCommand(
            purchaseInput.getCompanyId(),
            toDomain(PurchaseType.class, purchaseInput.getType(), "PURCHASE_TYPE_", null, "type", errors),
            parseUuid(purchaseInput.getSupplierId(), "supplierId", errors),
            parseDate(purchaseInput.getDocumentDate(), "documentDate", errors),
            blankToNull(purchaseInput.getSupplierInvoiceNumber()),
            toDomain(ReceiptType.class, purchaseInput.getReceiptType(), "RECEIPT_TYPE_", null, "receiptType", errors),
            ncf == null ? null : ncf.toUpperCase(Locale.ROOT),
            toDomain(PaymentCondition.class, purchaseInput.getPaymentCondition(), "PAYMENT_CONDITION_", null,
                "paymentCondition",
                errors),
            parseDate(purchaseInput.getDueDate(), "dueDate", errors),
            blankToNull(purchaseInput.getNotes()),
            toDomain(PurchaseStatus.class, purchaseInput.getStatus(), "PURCHASE_STATUS_", null, "status", errors),
            lines,
            toDomain(ReceptionStatus.class, purchaseInput.getReceptionStatus(), "RECEPTION_STATUS_", null,
                "receptionStatus",
                errors),
            blankToNull(purchaseInput.getWarehouse()),
            toDomain(AssetCategory.class, purchaseInput.getAssetCategory(), "ASSET_CATEGORY_", null, "assetCategory",
                errors),
            purchaseInput.hasExpense() ? toExpense(purchaseInput.getExpense(), errors) : null,
            new CashPayment(
                toDomain(SupplierPaymentMethod.class, purchaseInput.getPaymentMethod(), METHOD, null, "paymentMethod",
                    errors),
                parseUuid(purchaseInput.getPaymentAccountId(), "paymentAccount", errors),
                blankToNull(purchaseInput.getPaymentReference())),
            toDomain(CostType.class, purchaseInput.getCostType(), COST_TYPE, null, "costType", errors),
            parseDecimal(purchaseInput.getServicesAmount(), "servicesAmount", errors),
            toWithholding(purchaseInput.getWithholding(), errors),
            toTaxes(purchaseInput.getTaxes(), errors),
            parseUuid(purchaseInput.getWarehouseId(), "warehouseId", errors));
        PurchasePolicy.validate(values, errors);
        return values;
    }

    /** What is absent is zero. */
    private static PurchaseTaxes toTaxes(com.sanigest.contract.purchasing.v1.PurchaseTaxes purchaseTaxes,
        ValidationErrors errors) {
        return new PurchaseTaxes(
            parseDecimal(purchaseTaxes.getSelectiveTax(), "taxes.selectiveTax", errors),
            parseDecimal(purchaseTaxes.getOtherTaxes(), "taxes.otherTaxes", errors),
            parseDecimal(purchaseTaxes.getLegalTip(), "taxes.legalTip", errors),
            parseDecimal(purchaseTaxes.getItbisToCost(), "taxes.itbisToCost", errors),
            parseDecimal(purchaseTaxes.getItbisProportional(), "taxes.itbisProportional", errors));
    }

    private static AddedTaxes addedTaxes(com.sanigest.contract.purchasing.v1.AddedTaxes addedTaxes,
        ValidationErrors errors) {
        return new AddedTaxes(
            parseDecimal(addedTaxes.getSelectiveTax(), "taxes.selectiveTax", errors),
            parseDecimal(addedTaxes.getOtherTaxes(), "taxes.otherTaxes", errors),
            parseDecimal(addedTaxes.getLegalTip(), "taxes.legalTip", errors));
    }

    static com.sanigest.contract.purchasing.v1.AddedTaxes toProto(AddedTaxes addedTaxes) {
        return com.sanigest.contract.purchasing.v1.AddedTaxes.newBuilder()
            .setSelectiveTax(formatMoney(addedTaxes.selectiveTax()))
            .setOtherTaxes(formatMoney(addedTaxes.otherTaxes())).setLegalTip(formatMoney(addedTaxes.legalTip()))
            .build();
    }

    static com.sanigest.contract.purchasing.v1.PurchaseTaxes toProto(PurchaseTaxes purchaseTaxes) {
        return com.sanigest.contract.purchasing.v1.PurchaseTaxes.newBuilder()
            .setSelectiveTax(formatMoney(purchaseTaxes.selectiveTax()))
            .setOtherTaxes(formatMoney(purchaseTaxes.otherTaxes())).setLegalTip(formatMoney(purchaseTaxes.legalTip()))
            .setItbisToCost(formatMoney(purchaseTaxes.itbisToCost()))
            .setItbisProportional(formatMoney(purchaseTaxes.itbisProportional())).build();
    }

    /** Absent: {@link WithholdingCommand#NONE}. */
    static WithholdingCommand toWithholding(WithholdingInput withholdingInput, ValidationErrors errors) {
        return new WithholdingCommand(
            toDomain(WithholdingConcept.class, withholdingInput.getIsrConcept(), CONCEPT, null,
                "withholding.isrConcept", errors),
            parseDecimal(withholdingInput.getIsrBase(), "withholding.isrBase", errors),
            toDomain(WithholdingConcept.class, withholdingInput.getItbisConcept(), CONCEPT, null,
                "withholding.itbisConcept", errors),
            parseDecimal(withholdingInput.getItbisBase(), "withholding.itbisBase", errors));
    }

    private static PurchaseLineCommand toLine(PurchaseLineInput line, String path, ValidationErrors errors) {
        BigDecimal discount = parseDecimal(line.getDiscountPercent(), path + "discountPercent", errors);
        return new PurchaseLineCommand(
            parseUuid(line.getProductId(), path + "productId", errors),
            blankToNull(line.getDescription()),
            parseDecimal(line.getQuantity(), path + "quantity", errors),
            parseDecimal(line.getUnitCost(), path + "unitCost", errors),
            // Without a discount it is 0, unless the value sent is invalid (already reported).
            discount == null && line.getDiscountPercent().isBlank() ? BigDecimal.ZERO : discount,
            parseDecimal(line.getItbisRate(), path + "itbisRate", errors)).withUnit(blankToNull(line.getUnit()), BigDecimal.ONE);
    }

    private static ExpenseCommand toExpense(ExpenseInput expense, ValidationErrors errors) {
        return new ExpenseCommand(
            toDomain(ExpenseCategory.class, expense.getCategory(), "EXPENSE_CATEGORY_", null, "expense.category",
                errors),
            blankToNull(expense.getConcept()),
            parseDecimal(expense.getAmount(), "expense.amount", errors),
            parseDecimal(expense.getItbisRate(), "expense.itbisRate", errors));
    }

    public PurchaseResponse toResponse(Purchase purchase) {
        var builder = PurchaseResponse.newBuilder()
            .setId(purchase.getId().toString())
            .setCompanyId(purchase.getCompanyId())
            .setNumber(purchase.getNumber())
            .setType(toProto(com.sanigest.contract.purchasing.v1.PurchaseType.class, "PURCHASE_TYPE_",
                purchase.getType()))
            .setStatus(toProto(com.sanigest.contract.purchasing.v1.PurchaseStatus.class, "PURCHASE_STATUS_",
                purchase.getStatus()))
            .setSupplierId(purchase.getSupplierId().toString())
            .setSupplierName(purchase.getSupplierName())
            .setDocumentDate(purchase.getDocumentDate().toString())
            .setSupplierInvoiceNumber(orEmpty(purchase.getSupplierInvoiceNumber()))
            .setReceiptType(toProto(com.sanigest.contract.purchasing.v1.ReceiptType.class, "RECEIPT_TYPE_",
                purchase.getReceiptType()))
            .setNcf(orEmpty(purchase.getNcf()))
            .setPaymentCondition(toProto(com.sanigest.contract.purchasing.v1.PaymentCondition.class,
                "PAYMENT_CONDITION_", purchase.getPaymentCondition()))
            .setDueDate(purchase.getDueDate() == null ? "" : purchase.getDueDate().toString())
            .setNotes(orEmpty(purchase.getNotes()))
            .setPaymentAccountId(purchase.getPaymentAccountId() == null ? "" : purchase.getPaymentAccountId()
                .toString())
            .setPaymentReference(orEmpty(purchase.getPaymentReference()))
            .setWarehouse(orEmpty(purchase.getWarehouse()))
            .setWarehouseId(orEmpty(purchase.getWarehouseId()))
            .setCostType(toProto(com.sanigest.contract.purchasing.v1.CostType.class, COST_TYPE, purchase.getCostType()))
            .setGoodsAmount(formatMoney(purchase.getGoodsAmount()))
            .setServicesAmount(formatMoney(purchase.getServicesAmount()))
            .setSubtotal(formatMoney(purchase.getSubtotal()))
            .setDiscount(formatMoney(purchase.getDiscount()))
            .setItbis(formatMoney(purchase.getItbis()))
            .setTotal(formatMoney(purchase.getTotal()))
            .setCredited(formatMoney(purchase.getCredited()))
            .setDebited(formatMoney(purchase.getDebited()))
            .setIsrWithheld(formatMoney(purchase.getIsrWithheld()))
            .setItbisWithheld(formatMoney(purchase.getItbisWithheld()))
            .setTaxes(toProto(purchase.getTaxes()))
            .setBalance(formatMoney(purchase.getBalance()))
            .setPaymentStatus(paymentStatus(purchase))
            .setCreatedBy(purchase.getCreatedBy().toString())
            .setVersion(purchase.getVersion());
        if (purchase.getPaymentMethod() != null) {
            builder.setPaymentMethod(toProto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD,
                purchase.getPaymentMethod()));
        }
        if (purchase.getReceptionStatus() != null) {
            builder.setReceptionStatus(toProto(com.sanigest.contract.purchasing.v1.ReceptionStatus.class,
                "RECEPTION_STATUS_", purchase.getReceptionStatus()));
        }
        if (purchase.getAssetCategory() != null) {
            builder.setAssetCategory(toProto(com.sanigest.contract.purchasing.v1.AssetCategory.class, "ASSET_CATEGORY_",
                purchase.getAssetCategory()));
        }
        for (PurchaseLine line : purchase.getLines()) {
            builder.addLines(com.sanigest.contract.purchasing.v1.PurchaseLine.newBuilder()
                .setProductId(line.getProductId() == null ? "" : line.getProductId().toString())
                .setProductName(orEmpty(line.getProductName()))
                .setDescription(orEmpty(line.getDescription()))
                .setQuantity(formatQuantity(line.getQuantity()))
                .setUnit(orEmpty(line.getUnit()))
                .setUnitFactor(formatQuantity(line.getUnitFactor()))
                .setUnitCost(formatMoney(line.getUnitCost()))
                .setDiscountPercent(formatMoney(line.getDiscountPercent()))
                .setItbisRate(formatMoney(line.getItbisRate()))
                .setSubtotal(formatMoney(line.getSubtotal()))
                .setDiscount(formatMoney(line.getDiscount()))
                .setItbis(formatMoney(line.getItbis()))
                .setTotal(formatMoney(line.getTotal())));
        }
        if (purchase.getType() == PurchaseType.EXPENSE) {
            builder.setExpense(Expense.newBuilder()
                .setCategory(toProto(com.sanigest.contract.purchasing.v1.ExpenseCategory.class, "EXPENSE_CATEGORY_",
                    purchase.getExpenseCategory()))
                .setConcept(purchase.getExpenseConcept())
                .setAmount(formatMoney(purchase.getExpenseAmount()))
                .setItbisRate(formatMoney(purchase.getExpenseItbisRate()))
                .setItbis(formatMoney(purchase.getItbis()))
                .setTotal(formatMoney(purchase.getTotal())));
        }
        if (purchase.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(purchase.getCreatedAt()));
        if (purchase.getUpdatedAt() != null) builder.setUpdatedAt(toTimestamp(purchase.getUpdatedAt()));
        return builder.build();
    }

    public PurchaseSummary toSummary(Purchase purchase) {
        return PurchaseSummary.newBuilder()
            .setId(purchase.getId().toString())
            .setNumber(purchase.getNumber())
            .setConcept(purchase.getConcept())
            .setLineCount(purchase.getLineCount())
            .setSupplierId(purchase.getSupplierId().toString())
            .setSupplierName(purchase.getSupplierName())
            .setDocumentDate(purchase.getDocumentDate().toString())
            .setType(toProto(com.sanigest.contract.purchasing.v1.PurchaseType.class, "PURCHASE_TYPE_",
                purchase.getType()))
            .setTotal(formatMoney(purchase.getTotal()))
            .setCredited(formatMoney(purchase.getCredited()))
            .setDebited(formatMoney(purchase.getDebited()))
            .setBalance(formatMoney(purchase.getBalance()))
            .setPaymentStatus(paymentStatus(purchase))
            .setStatus(toProto(com.sanigest.contract.purchasing.v1.PurchaseStatus.class, "PURCHASE_STATUS_",
                purchase.getStatus()))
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
                .setPurchases(formatMoney(totals.purchases()))
                .setExpenses(formatMoney(totals.expenses()))
                .setAssets(formatMoney(totals.assets()))
                .setOutstanding(formatMoney(totals.outstanding()))
                .setPaid(formatMoney(totals.paid()))
                .setTotal(formatMoney(totals.total())))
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
            lines.add(new ReceptionLineCommand(parseUuid(line.getProductId(), path + "productId", errors),
                parseDecimal(line.getQuantity(), path + "quantity", errors),
                lot == null ? null : lot.toUpperCase(Locale.ROOT),
                parseDate(line.getExpiresOn(), path + "expiresOn", errors),
                SerialNumbers.parse(line.getSerialsList(), path + "serials", errors)));
        }
        var command = new RegisterReceptionCommand(request.getCompanyId(), purchaseId,
            parseDate(request.getReceptionDate(), "receptionDate", errors), blankToNull(request.getNotes()), lines,
            request.getPurchaseVersion(), parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            parseUuid(request.getWarehouseId(), "warehouseId", errors));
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
        return RegisterReceptionResponse.newBuilder().setReception(toReception(result.reception()))
            .setDetail(toResponse(result.detail())).build();
    }

    public com.sanigest.contract.purchasing.v1.PurchaseReceptions toResponse(PurchaseReceptions detail) {
        var builder = com.sanigest.contract.purchasing.v1.PurchaseReceptions.newBuilder()
            .setPurchaseId(detail.purchaseId().toString())
            .setReceptionStatus(toProto(com.sanigest.contract.purchasing.v1.ReceptionStatus.class, "RECEPTION_STATUS_",
                detail.status()))
            .setPurchaseVersion(detail.purchaseVersion());
        detail.products().forEach(receptionProduct -> builder.addProducts(ReceptionProduct.newBuilder()
            .setProductId(receptionProduct.productId().toString())
            .setProductName(receptionProduct.productName())
            .setOrdered(formatQuantity(receptionProduct.ordered()))
            .setReceived(formatQuantity(receptionProduct.received()))
            .setPending(formatQuantity(receptionProduct.pending()))));
        detail.receptions().forEach(purchaseReception -> builder.addReceptions(toReception(purchaseReception)));
        return builder.build();
    }

    private static ReceptionLine.Builder toLine(PurchaseReceptionLine line) {
        return ReceptionLine.newBuilder()
            .setProductId(line.getProductId().toString())
            .setProductName(line.getProductName())
            .setQuantity(formatQuantity(line.getQuantity()))
            .setLot(orEmpty(line.getLot()))
            .addAllSerials(line.getSerials())
            .setExpiresOn(line.getExpiresOn() == null ? "" : line.getExpiresOn().toString());
    }

    private static Reception toReception(PurchaseReception purchaseReception) {
        var builder = Reception.newBuilder()
            .setId(purchaseReception.getId().toString())
            .setNumber(purchaseReception.getNumber())
            .setReceptionDate(purchaseReception.getReceptionDate().toString())
            .setNotes(orEmpty(purchaseReception.getNotes()))
            .setWarehouseId(orEmpty(purchaseReception.getWarehouseId()))
            .setCreatedBy(purchaseReception.getCreatedByName());
        purchaseReception.getLines().forEach(line -> builder.addLines(toLine(line)));
        if (purchaseReception.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(purchaseReception.getCreatedAt()));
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
            returned.add(new ReceptionLineCommand(parseUuid(line.getProductId(), path + "productId", errors),
                parseDecimal(line.getQuantity(), path + "quantity", errors), null, null,
                SerialNumbers.parse(line.getSerialsList(), path + "serials", errors)));
        }
        String ncf = blankToNull(request.getNcf());
        var command = new RegisterSupplierNoteCommand(request.getCompanyId(), purchaseId, request.getPurchaseVersion(),
            toDomain(SupplierNoteKind.class, request.getKind(), NOTE_KIND, null, "kind", errors),
            ncf == null ? null : ncf.toUpperCase(Locale.ROOT),
            parseDate(request.getNoteDate(), "noteDate", errors),
            blankToNull(request.getReason()),
            zeroIfBlank(request.getGoodsAmount(), "goodsAmount", errors),
            zeroIfBlank(request.getServicesAmount(), "servicesAmount", errors),
            zeroIfBlank(request.getItbis(), "itbis", errors),
            addedTaxes(request.getTaxes(), errors),
            returned,
            new CashPayment(
                toDomain(SupplierPaymentMethod.class, request.getPaymentMethod(), METHOD, null, "paymentMethod", errors),
                parseUuid(request.getPaymentAccountId(), "paymentAccount", errors),
                blankToNull(request.getPaymentReference())),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            parseUuid(request.getWarehouseId(), "warehouseId", errors), false);
        SupplierNotePolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    private static BigDecimal zeroIfBlank(String value, String field, ValidationErrors errors) {
        return value.isBlank() ? BigDecimal.ZERO : parseDecimal(value, field, errors);
    }

    public com.sanigest.contract.purchasing.v1.SupplierNotes toResponse(SupplierNotes detail) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierNotes.newBuilder()
            .setPurchaseId(detail.purchaseId().toString())
            .setPurchaseVersion(detail.purchaseVersion());
        detail.notes().forEach(supplierNote -> builder.addNotes(toResponse(supplierNote)));
        detail.returnable().forEach(returnable -> builder.addReturnable(ReturnableProduct.newBuilder()
            .setProductId(returnable.productId().toString())
            .setProductName(returnable.productName())
            .setQuantity(formatQuantity(returnable.quantity())).addAllSerials(returnable.serials())));
        return builder.build();
    }

    public com.sanigest.contract.purchasing.v1.SupplierNote toResponse(SupplierNote supplierNote) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierNote.newBuilder()
            .setId(supplierNote.getId().toString())
            .setNumber(supplierNote.getNumber())
            .setKind(toProto(com.sanigest.contract.purchasing.v1.SupplierNoteKind.class, NOTE_KIND,
                supplierNote.getKind()))
            .setNcf(supplierNote.getNcf())
            .setNoteDate(supplierNote.getNoteDate().toString())
            .setReason(supplierNote.getReason())
            .setGoodsAmount(formatMoney(supplierNote.getGoodsAmount()))
            .setServicesAmount(formatMoney(supplierNote.getServicesAmount()))
            .setItbis(formatMoney(supplierNote.getItbis()))
            .setTaxes(toProto(supplierNote.getTaxes()))
            .setTotal(formatMoney(supplierNote.getTotal()))
            .setSettled(formatMoney(supplierNote.getSettled()))
            .setPaymentAccountId(supplierNote.getPaymentAccountId() == null ? "" : supplierNote.getPaymentAccountId()
                .toString())
            .setPaymentReference(orEmpty(supplierNote.getPaymentReference()))
            .setWarehouseId(orEmpty(supplierNote.getWarehouseId()))
            .setCreatedBy(supplierNote.getCreatedByName())
            .setCreatedAt(toTimestamp(supplierNote.getCreatedAt()));
        if (supplierNote.getPaymentMethod() != null) {
            builder.setPaymentMethod(toProto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD,
                supplierNote.getPaymentMethod()));
        }
        supplierNote.getReturned().forEach(line -> builder.addReturned(toLine(line)));
        return builder.build();
    }

    static PurchasePaymentStatus paymentStatus(Purchase purchase) {
        return purchase.getPaymentStatus() == null ? PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_UNSPECIFIED
            : toProto(PurchasePaymentStatus.class, "PURCHASE_PAYMENT_STATUS_", purchase.getPaymentStatus());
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
    static UUID parseUuid(String value, String field, ValidationErrors errors) {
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

    static LocalDate parseDate(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException exception) {
            errors.reject(field, INVALID_DATE);
            return null;
        }
    }

    static BigDecimal parseDecimal(String value, String field, ValidationErrors errors) {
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

    static <P extends Enum<P>> P toProto(Class<P> type, String prefix, Enum<?> domain) {
        return Enum.valueOf(type, prefix + domain.name());
    }

    /** Money, percentages and rates: always with 2 decimals ({@code "18.00"}). */
    static String formatMoney(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }

    /** Quantity without trailing zeros ({@code "2"}, {@code "2.5"}). */
    static String formatQuantity(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString();
    }

    static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
