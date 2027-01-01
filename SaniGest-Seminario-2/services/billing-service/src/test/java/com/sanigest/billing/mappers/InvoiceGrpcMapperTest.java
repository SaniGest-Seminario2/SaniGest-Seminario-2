package com.sanigest.billing.mappers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceInput;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class InvoiceGrpcMapperTest {

    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";
    private static final String CUSTOMER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String ACCOUNT = "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b";
    private static final String PRODUCT = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

    private final InvoiceGrpcMapper mapper = new InvoiceGrpcMapper();

    private static InvoiceLineInput.Builder line() {
        return InvoiceLineInput.newBuilder().setProductId(PRODUCT).setQuantity("2").setUnitPrice("100.00")
            .setItbisRate("18.00");
    }

    private static InvoiceInput.Builder input() {
        return InvoiceInput.newBuilder()
            .setCompanyId(10)
            .setCustomerId(CUSTOMER)
            .setReceiptType(InvoiceReceiptType.INVOICE_RECEIPT_TYPE_CONSUMIDOR_FINAL)
            .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CASH)
            .setIssueDate("2026-12-20")
            .setPaymentMethod(PaymentMethod.PAYMENT_METHOD_CASH)
            .setPaymentAccountId(ACCOUNT)
            .setStatus(com.sanigest.contract.billing.v1.InvoiceStatus.INVOICE_STATUS_ISSUED)
            .addLines(line());
    }

    private static CreateInvoiceRequest create(InvoiceInput.Builder input) {
        return CreateInvoiceRequest.newBuilder().setInvoice(input).setIdempotencyKey(KEY).build();
    }

    private ServiceException invalid(CreateInvoiceRequest request) {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(request));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        return exception;
    }

    @Test
    void mapsAValidRequest() {
        var command = mapper.toCommand(create(input()));

        assertEquals(10, command.companyId());
        assertEquals(InvoiceStatus.ISSUED, command.values().status());
        assertEquals(PaymentCondition.CASH, command.values().paymentCondition());
        assertEquals(BigDecimal.ZERO, command.values().lines().getFirst().discountPercent());
    }

    @Test
    void reportsEveryMissingFieldAndTheIdempotencyKey() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateInvoiceRequest.newBuilder()
            .setInvoice(InvoiceInput.newBuilder().setCompanyId(10)).build()));

        String details = exception.getMessage();
        for (String field : new String[] {"customerId", "receiptType", "paymentCondition", "issueDate", "status",
                "lines", "idempotencyKey"}) {
            assertTrue(details.contains(field + ": "), field + " on " + details);
        }
    }

    @Test
    void dueDateOnlyAppliesToCredit() {
        var exception = invalid(create(input().setDueDate("2027-01-19")));
        assertTrue(exception.getMessage().contains("dueDate: onlyWithCredit"), exception.getMessage());

        var credit = input().setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT);
        assertTrue(invalid(create(credit)).getMessage().contains("dueDate: required"));
        assertTrue(invalid(create(credit.setDueDate("2026-12-19"))).getMessage()
            .contains("dueDate: dueBeforeIssue"));
    }

    @Test
    void anIssuedCashInvoiceSaysHowAndWhereItWasPaid() {
        var values = mapper.toCommand(create(input())).values();
        assertEquals(com.sanigest.billing.enums.type.PaymentMethod.CASH, values.cashPayment().method());
        assertEquals(ACCOUNT, values.cashPayment().accountId().toString());

        var missing = input().clearPaymentMethod().clearPaymentAccountId();
        String details = invalid(create(missing)).getMessage();
        assertTrue(details.contains("paymentMethod: required"), details);
        assertTrue(details.contains("paymentAccount: required"), details);
        assertTrue(invalid(create(input().setPaymentMethod(PaymentMethod.PAYMENT_METHOD_TRANSFER))).getMessage()
            .contains("paymentReference: requiredForTransferOrCheck"));

        // A draft can leave it for later.
        mapper.toCommand(create(missing.setStatus(com.sanigest.contract.billing.v1.InvoiceStatus.INVOICE_STATUS_DRAFT)));

        String credit = invalid(create(input().setDueDate("2027-01-19")
            .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT))).getMessage();
        assertTrue(credit.contains("paymentMethod: onlyWithCash"), credit);
        assertTrue(credit.contains("paymentAccount: onlyWithCash"), credit);
    }

    @Test
    void theIncomeTypeAndOtherTaxesAreOptional() {
        var plain = mapper.toCommand(create(input())).values();
        assertEquals(com.sanigest.billing.enums.type.IncomeType.OPERATIONS, plain.incomeType());
        assertEquals(0, plain.taxes().added().signum());

        var values = mapper.toCommand(create(input().setIncomeType(IncomeType.INCOME_TYPE_RENTAL)
            .setTaxes(SaleTaxes.newBuilder().setLegalTip("20").setOtherTaxes("4.50")))).values();
        assertEquals(com.sanigest.billing.enums.type.IncomeType.RENTAL, values.incomeType());
        assertEquals(0, new BigDecimal("24.50").compareTo(values.taxes().added()));
    }

    @Test
    void validatesTheOtherTaxesWithTheirPath() {
        String details = invalid(create(input().setTaxes(SaleTaxes.newBuilder().setSelectiveTax("-1").setOtherTaxes("abc")
            .setLegalTip("1.005")))).getMessage();
        assertTrue(details.contains("taxes.selectiveTax: mustBeDecimal"), details);
        assertTrue(details.contains("taxes.otherTaxes: "), details);
        assertTrue(details.contains("taxes.legalTip: maxDecimals(max=2)"), details);

        var tip = SaleTaxes.newBuilder().setLegalTip("10.00");
        assertTrue(invalid(create(input().clearLines().addLines(line().setUnitPrice("0")).setTaxes(tip))).getMessage()
            .contains("taxes: taxesWithoutNet"));
        var max = InvoicePolicy.MAX_AMOUNT.subtract(new BigDecimal("0.01")).toPlainString();
        assertTrue(invalid(create(input().setTaxes(SaleTaxes.newBuilder().setOtherTaxes(max)))).getMessage()
            .contains("taxes: totalOverMaximum"));
    }

    @Test
    void aLineCanSayItsLot() {
        var lines = mapper.toCommand(create(input().clearLines().addLines(line().setLot(" may-1 ")).addLines(line()))).values().lines();
        assertEquals("MAY-1", lines.getFirst().lot());
        assertNull(lines.getLast().lot());
        var exception = invalid(create(input().clearLines().addLines(line().setLot("L".repeat(61)))));
        assertTrue(exception.getMessage().contains("lines[0].lot: maxCharacters(max=60)"), exception.getMessage());
    }

    @Test
    void anExemptLineMustHaveRateZero() {
        var exception = invalid(create(input().clearLines().addLines(line().setItbisExempt(true))));
        assertTrue(exception.getMessage().contains("lines[0].itbisRate: exemptLineRate"), exception.getMessage());

        var exempt = mapper.toCommand(create(input().clearLines().addLines(line().setItbisRate("0.00")
            .setItbisExempt(true))));
        assertTrue(exempt.values().lines().getFirst().itbisExempt());
    }

    @Test
    void theItbisRateIsOneOfTheDgiiRates() {
        for (String rate : new String[] {"18", "16.00", "0"}) {
            mapper.toCommand(create(input().clearLines().addLines(line().setItbisRate(rate))));
        }
        for (String rate : new String[] {"17", "18.5", "100"}) {
            var exception = invalid(create(input().clearLines().addLines(line().setItbisRate(rate))));
            assertTrue(exception.getMessage().contains("lines[0].itbisRate: itbisRate"), exception.getMessage());
        }
    }

    @Test
    void validatesLineNumbersWithTheirPath() {
        var exception = invalid(create(input().clearLines()
            .addLines(line().setQuantity("0"))
            .addLines(line().setUnitPrice("1.001").setDiscountPercent("101"))
            .addLines(line().setProductId("no-uuid").setItbisRate("-1"))));

        String details = exception.getMessage();
        assertTrue(details.contains("lines[0].quantity: greaterThan(min=0)"), details);
        assertTrue(details.contains("lines[1].unitPrice: maxDecimals(max=2)"), details);
        assertTrue(details.contains("lines[1].discountPercent: between(min=0|max=100)"), details);
        assertTrue(details.contains("lines[2].productId: invalidUuid"), details);
        assertTrue(details.contains("lines[2].itbisRate: mustBeDecimal"), details);
    }

    @Test
    void anInvoiceIdThatIsNotAUuidIsNotFound() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(UpdateInvoiceRequest.newBuilder()
            .setInvoiceId("FAC-000001").setInvoice(input()).build()));
        assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
    }

    @Test
    void listRejectsAnInvertedDateRange() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toQuery(ListInvoicesRequest.newBuilder()
            .setCompanyId(10).setFrom("2026-12-31").setTo("2026-12-01").build()));
        assertTrue(exception.getMessage().contains("from: fromAfterTo"), exception.getMessage());
    }
}
