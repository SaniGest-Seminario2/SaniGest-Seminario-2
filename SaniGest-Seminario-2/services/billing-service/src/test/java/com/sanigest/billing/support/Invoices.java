package com.sanigest.billing.support;

import com.sanigest.billing.dtos.CashPayment;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.entity.SaleTaxes;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.enums.ProductType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/** Datos de prueba de facturas. */
public final class Invoices {

    public static final UUID CUSTOMER = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    public static final UUID PRODUCT = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    public static final UUID SERVICE = UUID.fromString("9b2d5c1a-6e3f-4a8b-9c0d-1e2f3a4b5c6d");
    public static final LocalDate ISSUE_DATE = LocalDate.parse("2026-12-20");

    public static final InvoiceCustomer WITH_TAX_ID = new InvoiceCustomer(CUSTOMER, "Comercial Duarte SRL",
        "131000001", true);
    public static final InvoiceCustomer WITHOUT_TAX_ID = new InvoiceCustomer(CUSTOMER, "Ángel Pérez", null, true);
    public static final Map<UUID, CatalogItem> ITEMS = Map.of(
        PRODUCT, new CatalogItem("Resma papel carta", ProductType.PRODUCT, true, null, new BigDecimal("1000.00")),
        SERVICE, new CatalogItem("Instalación", ProductType.SERVICE, true, null, new BigDecimal("500")));

    private Invoices() {}

    /** 2 × 1000.00 con 10 % de descuento y 18 % de ITBIS, más un servicio exento de 500.00. */
    public static List<InvoiceLineCommand> lines() {
        return List.of(
            new InvoiceLineCommand(PRODUCT, new BigDecimal("2"), new BigDecimal("1000.00"), new BigDecimal("10"),
                new BigDecimal("18"), false),
            new InvoiceLineCommand(SERVICE, BigDecimal.ONE, new BigDecimal("500"), BigDecimal.ZERO, BigDecimal.ZERO,
                true));
    }

    public static InvoiceCommand invoice(long companyId, InvoiceStatus status, InvoiceReceiptType receiptType,
            PaymentCondition condition) {
        return new InvoiceCommand(companyId, CUSTOMER, receiptType, condition, ISSUE_DATE,
            condition == PaymentCondition.CREDIT ? ISSUE_DATE.plusDays(30) : null, "Entrega en tienda", status,
            lines(), condition == PaymentCondition.CASH ? paid(companyId) : null, null, null);
    }

    /** La misma factura con otro tipo de ingreso y lo que cobra además del importe. */
    public static InvoiceCommand taxed(InvoiceCommand c, IncomeType incomeType, SaleTaxes taxes) {
        return new InvoiceCommand(c.companyId(), c.customerId(), c.receiptType(), c.paymentCondition(), c.issueDate(),
            c.dueDate(), c.notes(), c.status(), c.lines(), c.cashPayment(), incomeType, taxes);
    }

    public static SaleTaxes taxes(String selectiveTax, String otherTaxes, String legalTip) {
        return new SaleTaxes(new BigDecimal(selectiveTax), new BigDecimal(otherTaxes), new BigDecimal(legalTip));
    }

    /** Cobrada en efectivo en {@link #account}. */
    public static CashPayment paid(long companyId) {
        return new CashPayment(PaymentMethod.CASH, account(companyId), null);
    }

    /** Cuenta de dinero de pruebas de cada empresa; existe después de {@link #insertAccounts}. */
    public static UUID account(long companyId) {
        return new UUID(0, companyId);
    }

    /** Las cuentas de las empresas 10 y 11. Repetirlo no hace nada. */
    public static void insertAccounts(JdbcTemplate jdbc) {
        for (long companyId : new long[] {10, 11}) {
            jdbc.update("""
                INSERT INTO money_accounts (id, company_id, name, type, active, created_at)
                VALUES (?, ?, 'Caja de pruebas', 'CASH', TRUE, now()) ON CONFLICT DO NOTHING""", account(companyId),
                companyId);
        }
    }

    public static InvoiceCommand cash(long companyId, InvoiceStatus status) {
        return invoice(companyId, status, InvoiceReceiptType.CONSUMIDOR_FINAL, PaymentCondition.CASH);
    }
}
