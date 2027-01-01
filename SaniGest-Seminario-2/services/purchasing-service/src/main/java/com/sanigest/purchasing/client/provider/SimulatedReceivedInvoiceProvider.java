package com.sanigest.purchasing.client.provider;

import com.sanigest.purchasing.dtos.command.AdditionalTax;
import com.sanigest.purchasing.dtos.integration.IncomingInvoice;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.embeddable.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.SimulatedInvoiceKind;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator.Amounts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Development only: nothing is received or sent. It makes up an invoice on credit at 30 days. */
public class SimulatedReceivedInvoiceProvider implements ReceivedInvoiceProvider {

    private static final int[] RNC_WEIGHTS = {7, 9, 8, 6, 5, 4, 3, 2};
    private static final BigDecimal ITBIS = new BigDecimal("18.00");

    @Override
    public boolean simulated() {
        return true;
    }

    @Override
    public void respond(ReceivedInvoice invoice) {
        // It is taken as delivered.
    }

    /** From an issuer the company does not have registered. */
    public static IncomingInvoice fromUnknownIssuer(SimulatedInvoiceKind kind, LocalDate today) {
        return buildInvoice(kind, randomRnc(), switch (kind) {
            case SUPPLIES -> "Papelería Arcoíris SRL";
            case RESTAURANT -> "Restaurante Brisas del Ozama SRL";
            case TELECOM -> "Telecomunicaciones Cibao Norte SRL";
        }, today);
    }

    public static IncomingInvoice buildInvoice(SimulatedInvoiceKind kind, String issuerTaxId, String issuerName,
        LocalDate today) {
        var lines = switch (kind) {
            case SUPPLIES -> List.of(buildLine("Resma de papel bond 8 1/2 x 11", "5", "285.00", "0.00"),
                buildLine("Tóner negro para impresora láser", "1", "3450.00", "5.00"));
            case RESTAURANT -> List.of(buildLine("Almuerzo de trabajo", "6", "850.00", "0.00"));
            case TELECOM -> List.of(buildLine("Internet empresarial de 300 Mbps", "1", "4500.00", "0.00"),
                buildLine("Línea móvil con datos", "3", "950.00", "0.00"));
        };
        var sum = PurchaseCalculator.sum(lines.stream().map(SimulatedReceivedInvoiceProvider::calculateAmounts)
            .toList());
        var net = sum.subtotal().subtract(sum.discount());
        var taxes = switch (kind) {
            case SUPPLIES -> List.<AdditionalTax>of();
            case RESTAURANT -> List.of(buildTax(AdditionalTax.LEGAL_TIP, net, "0.10"));
            case TELECOM -> List.of(buildTax(AdditionalTax.CDT, net, "0.02"),
                buildTax(AdditionalTax.SELECTIVE_TELECOM, net, "0.10"));
        };
        var amounts = new Amounts(sum.subtotal(), sum.discount(), sum.itbis(),
            sum.total().add(AdditionalTax.classify(taxes).total()));
        String ncf = "E31" + String.format("%010d", ThreadLocalRandom.current().nextLong(1, 10_000_000_000L));
        return new IncomingInvoice(issuerTaxId, issuerName, ncf, today, PaymentCondition.CREDIT, today.plusDays(30),
            amounts, taxes, lines);
    }

    private static AdditionalTax buildTax(String code, BigDecimal net, String rate) {
        return new AdditionalTax(code, PurchaseCalculator.roundToCents(net.multiply(new BigDecimal(rate))));
    }

    private static ReceivedInvoiceLine buildLine(String description, String quantity, String price,
        String discountPercent) {
        var units = new BigDecimal(quantity);
        var unitPrice = new BigDecimal(price);
        var discount = new BigDecimal(discountPercent);
        return new ReceivedInvoiceLine(description, units, unitPrice, discount, ITBIS,
            PurchaseCalculator.calculateLine(units, unitPrice, discount, ITBIS).total());
    }

    private static Amounts calculateAmounts(ReceivedInvoiceLine receivedInvoiceLine) {
        return PurchaseCalculator.calculateLine(receivedInvoiceLine.getQuantity(), receivedInvoiceLine.getUnitPrice(),
            receivedInvoiceLine.getDiscountPercent(), receivedInvoiceLine.getItbisRate());
    }

    /** RNC with a valid check digit: the issuer can be registered as a supplier. */
    private static String randomRnc() {
        String base = "1" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        int sum = 0;
        for (int i = 0; i < RNC_WEIGHTS.length; i++) sum += (base.charAt(i) - '0') * RNC_WEIGHTS[i];
        int remainder = sum % 11;
        return base + (remainder == 0 ? 2 : remainder == 1 ? 1 : 11 - remainder);
    }
}
