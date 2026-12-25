package com.sanigest.purchasing.client;

import com.sanigest.purchasing.dtos.IncomingInvoice;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.policy.PurchaseCalculator;
import com.sanigest.purchasing.policy.PurchaseCalculator.Amounts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Solo desarrollo: no se recibe ni se envía nada. Inventa una factura a crédito a 30 días. */
public class SimulatedReceivedInvoiceProvider implements ReceivedInvoiceProvider {

    static final String UNKNOWN_ISSUER = "Suplidora Simulada SRL";
    private static final int[] RNC_WEIGHTS = {7, 9, 8, 6, 5, 4, 3, 2};
    private static final BigDecimal ITBIS = new BigDecimal("18.00");

    @Override
    public boolean simulated() {
        return true;
    }

    @Override
    public void respond(ReceivedInvoice invoice) {
        // Se da por entregada.
    }

    /** De un emisor que la empresa no tiene registrado. */
    public static IncomingInvoice fromUnknownIssuer(LocalDate today) {
        return invoice(randomRnc(), UNKNOWN_ISSUER, today);
    }

    public static IncomingInvoice invoice(String issuerTaxId, String issuerName, LocalDate today) {
        var paper = line("Resma de papel bond 8 1/2 x 11", "5", "285.00", "0.00");
        var toner = line("Tóner negro para impresora láser", "1", "3450.00", "5.00");
        var lines = List.of(paper, toner);
        var amounts = PurchaseCalculator.sum(lines.stream().map(SimulatedReceivedInvoiceProvider::amounts).toList());
        String ncf = "E31" + String.format("%010d", ThreadLocalRandom.current().nextLong(1, 10_000_000_000L));
        return new IncomingInvoice(issuerTaxId, issuerName, ncf, today, PaymentCondition.CREDIT, today.plusDays(30),
            amounts, lines);
    }

    private static ReceivedInvoiceLine line(String description, String quantity, String price, String discountPercent) {
        var units = new BigDecimal(quantity);
        var unitPrice = new BigDecimal(price);
        var discount = new BigDecimal(discountPercent);
        return new ReceivedInvoiceLine(description, units, unitPrice, discount, ITBIS,
            PurchaseCalculator.line(units, unitPrice, discount, ITBIS).total());
    }

    private static Amounts amounts(ReceivedInvoiceLine l) {
        return PurchaseCalculator.line(l.getQuantity(), l.getUnitPrice(), l.getDiscountPercent(), l.getItbisRate());
    }

    /** RNC con dígito verificador válido: el emisor se puede registrar como proveedor. */
    private static String randomRnc() {
        String base = "1" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        int sum = 0;
        for (int i = 0; i < RNC_WEIGHTS.length; i++) sum += (base.charAt(i) - '0') * RNC_WEIGHTS[i];
        int remainder = sum % 11;
        return base + (remainder == 0 ? 2 : remainder == 1 ? 1 : 11 - remainder);
    }
}
