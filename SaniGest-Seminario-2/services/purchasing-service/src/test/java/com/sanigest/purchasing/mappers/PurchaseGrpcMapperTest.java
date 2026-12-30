package com.sanigest.purchasing.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.purchasing.v1.AssetCategory;
import com.sanigest.contract.purchasing.v1.CostType;
import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.ExpenseCategory;
import com.sanigest.contract.purchasing.v1.ExpenseInput;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.PaymentCondition;
import com.sanigest.contract.purchasing.v1.PurchaseInput;
import com.sanigest.contract.purchasing.v1.ReceptionLineInput;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.PurchaseLineInput;
import com.sanigest.contract.purchasing.v1.PurchaseStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.ReceiptType;
import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.enums.PurchaseSort;

import com.sanigest.purchasing.entity.PurchaseTaxes;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class PurchaseGrpcMapperTest {

    private static final String SUPPLIER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String PRODUCT = "7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d";
    private static final String ACCOUNT = "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final PurchaseGrpcMapper mapper = new PurchaseGrpcMapper();

    private static PurchaseLineInput.Builder productLine() {
        return PurchaseLineInput.newBuilder().setProductId(PRODUCT).setQuantity("2").setUnitCost("100.00")
            .setItbisRate("18");
    }

    private static PurchaseInput.Builder purchase() {
        return PurchaseInput.newBuilder().setCompanyId(10).setType(PurchaseType.PURCHASE_TYPE_PURCHASE)
            .setSupplierId(SUPPLIER).setDocumentDate("2026-03-10")
            .setReceiptType(ReceiptType.RECEIPT_TYPE_CREDITO_FISCAL).setNcf(" b0100000001 ")
            .setPaymentCondition(PaymentCondition.PAYMENT_CONDITION_CASH)
            .setPaymentMethod(SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_CASH).setPaymentAccountId(ACCOUNT)
            .setStatus(PurchaseStatus.PURCHASE_STATUS_REGISTERED)
            .setReceptionStatus(ReceptionStatus.RECEPTION_STATUS_PENDING)
            .addLines(productLine());
    }

    private static ServiceException invalid(PurchaseInput.Builder input) {
        return invalid(input, KEY);
    }

    private static ServiceException invalid(PurchaseInput.Builder input, String key) {
        var e = assertThrows(ServiceException.class, () -> new PurchaseGrpcMapper().toCommand(
            CreatePurchaseRequest.newBuilder().setPurchase(input).setIdempotencyKey(key).build()));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        return e;
    }

    @Test
    void validPurchaseIsParsedAndNormalized() {
        var command = mapper.toCommand(CreatePurchaseRequest.newBuilder().setPurchase(purchase())
            .setIdempotencyKey(KEY).build());
        var values = command.values();
        assertEquals(UUID.fromString(KEY), command.idempotencyKey());
        assertEquals(com.sanigest.purchasing.enums.PurchaseType.PURCHASE, values.type());
        assertEquals("B0100000001", values.ncf());
        assertEquals(BigDecimal.ZERO, values.lines().getFirst().discountPercent());
        assertNull(values.dueDate());
    }

    @Test
    void requiresTheIdempotencyKey() {
        assertTrue(invalid(purchase(), "").getMessage().contains("idempotencyKey: Es obligatorio"));
        assertTrue(invalid(purchase(), "not-a-uuid").getMessage().contains("idempotencyKey: Debe ser un UUID válido"));
    }

    @Test
    void reportsEveryProblemWithLinePaths() {
        var e = invalid(purchase().clearLines()
            .addLines(productLine().setQuantity("0").setUnitCost("1.234"))
            .addLines(productLine().setProductId("").setItbisRate("18.01").setDiscountPercent("x")));
        String details = e.getMessage();
        assertTrue(details.contains("lines[0].quantity: Debe ser mayor que 0"), details);
        assertTrue(details.contains("lines[0].unitCost: Debe tener como máximo 2 decimales"), details);
        assertTrue(details.contains("lines[1].productId: Es obligatorio"), details);
        assertTrue(details.contains("lines[1].itbisRate: Debe estar entre 0 y 18"), details);
        assertTrue(details.contains("lines[1].discountPercent: Debe ser un número decimal"), details);
    }

    @Test
    void quantityAcceptsUpToFourDecimals() {
        mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(purchase().clearLines().addLines(productLine().setQuantity("1.2345"))).build());
        assertTrue(invalid(purchase().clearLines().addLines(productLine().setQuantity("1.23456")))
            .getMessage().contains("lines[0].quantity: Debe tener como máximo 4 decimales"));
    }

    @Test
    void creditRequiresADueDateNotBeforeTheDocument() {
        var credit = purchase().setPaymentCondition(PaymentCondition.PAYMENT_CONDITION_CREDIT);
        assertTrue(invalid(credit).getMessage().contains("dueDate: Es obligatorio"));
        assertTrue(invalid(credit.setDueDate("2026-03-09")).getMessage()
            .contains("dueDate: Debe ser igual o posterior a documentDate"));
        assertTrue(invalid(purchase().setDueDate("2026-04-09")).getMessage()
            .contains("dueDate: No se admite con pago de contado"));
    }

    @Test
    void aCashRecordSaysHowAndFromWhereItWasPaid() {
        var missing = purchase().clearPaymentMethod().clearPaymentAccountId();
        String details = invalid(missing).getMessage();
        assertTrue(details.contains("paymentMethod: Es obligatorio"), details);
        assertTrue(details.contains("paymentAccount: Es obligatorio"), details);
        assertTrue(invalid(purchase().setPaymentMethod(SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_CHECK))
            .getMessage().contains("paymentReference: Es obligatoria con transferencia o cheque"));
        mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(missing.setStatus(PurchaseStatus.PURCHASE_STATUS_DRAFT)).build());

        String credit = invalid(purchase().setPaymentCondition(PaymentCondition.PAYMENT_CONDITION_CREDIT)
            .setDueDate("2026-04-09")).getMessage();
        assertTrue(credit.contains("paymentAccount: Solo se admite con pago de contado"), credit);
    }

    @Test
    void ncfFormatAndReceiptOtro() {
        assertTrue(invalid(purchase().setNcf("B01123")).getMessage().contains("ncf: Formato inválido"));
        assertTrue(invalid(purchase().setReceiptType(ReceiptType.RECEIPT_TYPE_OTRO)).getMessage()
            .contains("ncf: No se admite con el comprobante OTRO"));
        // e-CF: E + 2 + 10 digits.
        mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(purchase().setNcf("E310000000001")).build());
    }

    @Test
    void registeringRequiresTheNcfAndCostsAboveZeroButADraftDoesNot() {
        var incomplete = purchase().clearNcf().clearLines().addLines(productLine().setUnitCost("0"));
        String details = invalid(incomplete).getMessage();
        assertTrue(details.contains("ncf: Es obligatorio con este tipo de comprobante"), details);
        assertTrue(details.contains("lines[0].unitCost: Debe ser mayor que 0"), details);

        mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(incomplete.setStatus(PurchaseStatus.PURCHASE_STATUS_DRAFT)).build());
        // Without a tax receipt there is no NCF to ask for.
        mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(purchase().clearNcf().setReceiptType(ReceiptType.RECEIPT_TYPE_OTRO)).build());
    }

    @Test
    void aPartialReceptionIsRegisteredLaterWithItsQuantities() {
        assertTrue(invalid(purchase().setReceptionStatus(ReceptionStatus.RECEPTION_STATUS_PARTIAL)).getMessage()
            .contains("receptionStatus: Regístrala pendiente y anota lo recibido en Recepciones"));
    }

    @Test
    void fieldsOfAnotherTypeAreRejected() {
        var e = invalid(purchase().setAssetCategory(AssetCategory.ASSET_CATEGORY_FURNITURE)
            .setExpense(ExpenseInput.newBuilder().setConcept("x")));
        assertTrue(e.getMessage().contains("assetCategory: campo no permitido"), e.getMessage());
        assertTrue(e.getMessage().contains("expense: campo no permitido"), e.getMessage());
    }

    @Test
    void expenseNeedsItsBlockAndNoLines() {
        var expense = purchase().setType(PurchaseType.PURCHASE_TYPE_EXPENSE)
            .clearReceptionStatus().setReceiptType(ReceiptType.RECEIPT_TYPE_CONSUMO).setNcf("B0200000001");
        assertTrue(invalid(expense).getMessage().contains("expense: Es obligatorio"));
        assertTrue(invalid(expense).getMessage().contains("lines: campo no permitido"));

        var ok = expense.clearLines().setExpense(ExpenseInput.newBuilder()
            .setCategory(ExpenseCategory.EXPENSE_CATEGORY_RENT).setConcept("Alquiler").setAmount("25000")
            .setItbisRate("18"));
        var command = mapper.toCommand(CreatePurchaseRequest.newBuilder().setPurchase(ok).setIdempotencyKey(KEY)
            .build());
        assertEquals("Alquiler", command.values().expense().concept());
        assertNull(command.values().costType());
        assertNull(command.values().servicesAmount());

        // The effective rate may be other than 18, 16 or 0: construction carries the ITBIS on 10 % of the amount.
        ok.getExpenseBuilder().setItbisRate("1.8");
        var services = mapper.toCommand(CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY)
            .setPurchase(ok.setCostType(CostType.COST_TYPE_INSURANCE).setServicesAmount("25000")).build()).values();
        assertEquals(com.sanigest.purchasing.enums.CostType.INSURANCE, services.costType());
        assertEquals(new BigDecimal("25000"), services.servicesAmount());
        assertTrue(invalid(ok.setServicesAmount("25000.01")).getMessage()
            .contains("servicesAmount: No puede superar el importe sin ITBIS"));
    }

    /** 25,000.00 with 18 % ITBIS: 4,500.00. */
    @Test
    void otherTaxesAreOptionalAndFitInTheItbis() {
        var expense = purchase().setType(PurchaseType.PURCHASE_TYPE_EXPENSE).clearReceptionStatus().clearLines()
            .setExpense(ExpenseInput.newBuilder().setCategory(ExpenseCategory.EXPENSE_CATEGORY_OTHER).setConcept("Cena")
                .setAmount("25000").setItbisRate("18"));
        var request = CreatePurchaseRequest.newBuilder().setIdempotencyKey(KEY);
        assertEquals(PurchaseTaxes.NONE, mapper.toCommand(request.setPurchase(expense).build()).values().taxes());

        var taxes = expense.getTaxesBuilder().setLegalTip("2500").setItbisToCost("4000").setItbisProportional("500");
        var values = mapper.toCommand(request.setPurchase(expense).build()).values().taxes();
        assertEquals(new BigDecimal("2500"), values.legalTip());
        assertEquals(new BigDecimal("0.00"), values.selectiveTax());

        taxes.setItbisProportional("500.01");
        assertTrue(invalid(expense).getMessage().contains("taxes.itbisToCost: No puede superar el ITBIS facturado"));
        taxes.setItbisProportional("x").setOtherTaxes("0.001").setSelectiveTax("-1");
        var message = invalid(expense).getMessage();
        assertTrue(message.contains("taxes.itbisProportional: Debe ser un número decimal"), message);
        assertTrue(message.contains("taxes.otherTaxes: Debe tener como máximo 2 decimales"), message);
        assertTrue(message.contains("taxes.selectiveTax: Debe ser un número decimal"), message);
    }

    @Test
    void aPurchaseOfProductsHasNoServices() {
        assertTrue(invalid(purchase().setServicesAmount("10")).getMessage()
            .contains("servicesAmount: campo no permitido"));
    }

    @Test
    void assetLinesNeedADescriptionAndNoProduct() {
        var asset = purchase().setType(PurchaseType.PURCHASE_TYPE_ASSET).clearReceptionStatus()
            .setAssetCategory(AssetCategory.ASSET_CATEGORY_IT_EQUIPMENT);
        var e = invalid(asset);
        assertTrue(e.getMessage().contains("lines[0].description: Es obligatorio"), e.getMessage());
        assertTrue(e.getMessage().contains("lines[0].productId: campo no permitido"), e.getMessage());
    }

    @Test
    void receptionShapeIsValidated() {
        var request = RegisterReceptionRequest.newBuilder().setCompanyId(10).setPurchaseId(SUPPLIER)
            .setReceptionDate("2026-03-11").setIdempotencyKey(KEY).setPurchaseVersion(1)
            .addLines(ReceptionLineInput.newBuilder().setProductId(PRODUCT).setQuantity("1.5"));
        assertEquals(new BigDecimal("1.5"), mapper.toCommand(request.build()).lines().getFirst().quantity());

        var e = assertThrows(ServiceException.class, () -> mapper.toCommand(request.setReceptionDate("")
            .addLines(ReceptionLineInput.newBuilder().setProductId(PRODUCT).setQuantity("0")).build()));
        assertEquals("lines[1].productId: El producto está repetido; lines[1].quantity: Debe ser mayor que 0; "
            + "receptionDate: Es obligatorio", e.getMessage());
        assertTrue(assertThrows(ServiceException.class, () -> mapper.toCommand(request.setReceptionDate("2026-03-11")
            .clearLines().build())).getMessage().contains("lines: Debe tener entre 1 y 200 líneas"));
    }

    @Test
    void linesAreBetweenOneAndTwoHundred() {
        assertTrue(invalid(purchase().clearLines()).getMessage().contains("lines: Debe tener entre 1 y 200 líneas"));
        var many = purchase().clearLines();
        IntStream.range(0, 201).forEach(i -> many.addLines(productLine()));
        assertTrue(invalid(many).getMessage().contains("lines: Debe tener entre 1 y 200 líneas"));
    }

    @Test
    void invalidCompanyIdIsRejectedFirst() {
        var e = assertThrows(ServiceException.class, () -> mapper.toCommand(CreatePurchaseRequest.newBuilder()
            .setPurchase(purchase().setCompanyId(0)).setIdempotencyKey(KEY).build()));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
    }

    @Test
    void nonCanonicalIdIsNotFound() {
        var e = assertThrows(ServiceException.class, () -> mapper.toCommand(UpdatePurchaseRequest.newBuilder()
            .setPurchaseId("1-2-3-4-5").setPurchase(purchase()).build()));
        assertEquals(ErrorCode.NOT_FOUND, e.getCode());
    }

    @Test
    void listQueryDefaultsAndRangeCheck() {
        var query = mapper.toQuery(ListPurchasesRequest.newBuilder().setCompanyId(10).build());
        assertEquals(20, query.size());
        assertEquals(PurchaseSort.DOCUMENT_DATE_DESC, query.sort());

        var e = assertThrows(ServiceException.class, () -> mapper.toQuery(ListPurchasesRequest.newBuilder()
            .setCompanyId(10).setFrom("2026-03-10").setTo("2026-03-01").build()));
        assertEquals("from: Debe ser anterior o igual a to", e.getMessage());
    }
}
