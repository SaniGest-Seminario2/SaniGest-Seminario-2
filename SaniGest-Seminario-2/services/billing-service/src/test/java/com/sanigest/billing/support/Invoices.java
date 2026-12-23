package com.sanigest.billing.support;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.ProductType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
            lines());
    }

    public static InvoiceCommand cash(long companyId, InvoiceStatus status) {
        return invoice(companyId, status, InvoiceReceiptType.CONSUMIDOR_FINAL, PaymentCondition.CASH);
    }
}
