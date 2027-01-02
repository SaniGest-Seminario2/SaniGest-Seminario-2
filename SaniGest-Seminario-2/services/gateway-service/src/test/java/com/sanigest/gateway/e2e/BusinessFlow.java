package com.sanigest.gateway.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Assumptions;
import org.opentest4j.TestAbortedException;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.sanigest.gateway.e2e.E2EHttp.JSON;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The acceptance scenario of the whole ERP: from the supplier's invoice to the month's tax return, with figures worked
 * out by hand. Each step uses what the previous ones left, as a company would. When one fails, its message starts with
 * the step, and the following ones are skipped instead of failing for something that is not theirs.
 *
 * <p>To add a step: a public method here that calls {@link #step}, and its test in {@link SaniGestFullStackE2ETest}.
 */
final class BusinessFlow {

    // ---- Figures worked out by hand: never calculate them here with the application's own formulas ------------------
    // 20 laptops at 35,000 + ITBIS 18 %
    static final String PURCHASE_NET   = "700000.00";
    static final String PURCHASE_ITBIS = "126000.00";
    static final String PURCHASE_TOTAL = "826000.00";
    // 2 laptops at 45,000 + 2 mice at 900, + ITBIS 18 %
    static final String SALE_NET       = "91800.00";
    static final String SALE_ITBIS     = "16524.00";
    static final String SALE_TOTAL     = "108324.00";
    // The customer withholds 30 % of the ITBIS when paying
    static final String SALE_WITHHELD  = "4957.20";
    static final String NONE           = "0.00";

    private static final String PURCHASE_NCF = "B0100000042";
    private static final String SALE_NCF     = "B0100000001";

    /** One date for every document: the reports are asked by its month, even if the test runs past midnight. */
    private final LocalDate today = LocalDate.now(ZoneId.of("America/Santo_Domingo"));
    private final LocalDate dueDate = today.plusDays(30);
    private final String month = YearMonth.from(today).toString();

    private final HttpClient http = HttpClient.newHttpClient();
    private final String gateway;
    private final String mailpit;
    private final String token;
    private final String customerEmail = E2EHttp.uniqueEmail("customer");
    private final String customerTaxId = SaniGestFullStackE2ETest.taxId();
    private final String supplierTaxId = SaniGestFullStackE2ETest.taxId();

    private String brokenStep;
    private String company;
    private String bank;
    private String supplier;
    private String customer;
    private String laptop;
    private String mouse;
    private String advice;
    private String invoice;

    /** @param token of someone who does not need a company yet */
    BusinessFlow(String gateway, String mailpit, String token) {
        this.gateway = gateway;
        this.mailpit = mailpit;
        this.token = token;
    }

    // ---- Steps --------------------------------------------------------------------------------------------------

    void prepareCompany() {
        step("Preparation: company, products, customer and supplier", () -> {
            JsonNode created = send("POST", "/companies", fields(
                "name", "Flujo E2E", "legalName", "Flujo E2E SRL", "taxId", SaniGestFullStackE2ETest.taxId(),
                "companyType", "PERSONA_JURIDICA", "economicActivity", "COMERCIO", "email", "flow@e2e.test",
                "country", "DO", "province", "Santo Domingo", "municipality", "Santo Domingo Este", "currency", "DOP",
                "address", "Calle E2E 3"));
            company = "/companies/" + created.path("id").asText();

            var settings = (ObjectNode) send("GET", company + "/settings", null);
            settings.remove(List.of("companyId", "updatedAt", "updatedBy"));
            ((ObjectNode) settings.get("fiscal")).put("invoicingMode", "TRADITIONAL");
            ((ObjectNode) settings.get("documents")).put("emailInvoiceOnIssue", true);
            send("PUT", company + "/settings", settings);
            send("PUT", company + "/fiscal-sequences/B01",
                fields("from", 1, "to", 100, "expiresOn", (today.getYear() + 1) + "-12-31"));

            send("PUT", company + "/fiscal-sequences/B04",
                fields("from", 1, "to", 100, "expiresOn", (today.getYear() + 1) + "-12-31"));

            bank = id(send("POST", company + "/money-accounts", fields("name", "Banco E2E", "type", "BANK")));
            supplier = id(send("POST", company + "/suppliers", fields(
                "name", "TecnoImport E2E SRL", "taxId", supplierTaxId, "supplyType", "PRODUCTS",
                "category", "TECHNOLOGY_EQUIPMENT", "contactName", "Rafael Gil", "phone", "829-555-0202",
                "email", "supplier@e2e.test", "address", "Av. E2E 400", "paymentTerm", "CREDIT", "creditTermDays", 30)));
            customer = id(send("POST", company + "/customers", fields(
                "customerType", "LEGAL_ENTITY", "fullName", "Cliente E2E SRL", "taxId", customerTaxId,
                "fiscalReceiptType", "TAX_CREDIT", "paymentTerm", "BOTH", "category", "CORPORATE",
                "primaryPhone", "809-555-0103", "email", customerEmail, "address", "Av. E2E 45")));

            laptop = goods("Laptop", "35000.00", "45000.00", "0");
            mouse = goods("Mouse", "500.00", "900.00", "50");
            advice = id(send("POST", company + "/products", fields(
                "type", "SERVICE", "name", "Asesoría", "categoryId", category("CONSULTING"), "unit", "SERVICE",
                "cost", "0.00", "price", "100000.00", "taxRate", "0.00", "taxExempt", true, "trackInventory", false,
                "status", "ACTIVE", "availableForSale", true, "availableForPurchase", false)));
        });
    }

    void step3SupplierInvoiceOnCredit() {
        step("Step 3, the supplier's invoice on credit", () -> {
            JsonNode purchase = send("POST", company + "/purchases", fields(
                "type", "PURCHASE", "supplierId", supplier, "status", "REGISTERED",
                "documentDate", today.toString(), "receiptType", "CREDITO_FISCAL",
                "ncf", PURCHASE_NCF, "paymentCondition", "CREDIT",
                "dueDate", dueDate.toString(), "receptionStatus", "COMPLETE",
                "warehouse", "Almacén general",
                "lines", List.of(fields("productId", laptop, "quantity", "20", "unitCost", "35000.00",
                    "itbisRate", "18.00"))));
            expect("purchase subtotal", PURCHASE_NET, purchase.at("/subtotal"));
            expect("purchase ITBIS", PURCHASE_ITBIS, purchase.at("/itbis"));
            expect("purchase total", PURCHASE_TOTAL, purchase.at("/total"));

            JsonNode payable = send("GET", company + "/payables/" + id(purchase), null);
            expect("payable balance", PURCHASE_TOTAL, payable.at("/balance"));
            expect("payable due date", dueDate.toString(), payable.at("/dueDate"));
            expect("payable status", "PENDING", payable.at("/paymentStatus"));

            JsonNode report = send("GET", company + "/reports/606?month=" + month, null);
            assertEquals(1, report.path("rows").size(), "lines in the 606");
            JsonNode row = report.at("/rows/0");
            expect("606 NCF", PURCHASE_NCF, row.at("/ncf"));
            expect("606 supplier", supplierTaxId, row.at("/taxId"));
            expect("606 goods", PURCHASE_NET, row.at("/goods"));
            expect("606 services", NONE, row.at("/services"));
            expect("606 ITBIS", PURCHASE_ITBIS, row.at("/itbis"));
            expect("606 payment form (on credit)", "04", row.at("/paymentForm"));
            assertEquals(0, row.path("problems").size(), () -> "606 problems: " + row.path("problems"));
            expect("606 total invoiced", PURCHASE_NET, report.at("/totals/invoiced"));
            expect("606 total ITBIS", PURCHASE_ITBIS, report.at("/totals/itbis"));
            expectFileLine("606", PURCHASE_NCF, PURCHASE_NET, PURCHASE_ITBIS);

            awaitStock("laptops", laptop, 20);
        });
    }

    void step4SaleOnCredit() {
        step("Step 4, the sale on credit", () -> {
            var tooMany = call("POST", company + "/invoices", sale("ISSUED", 21, 2));
            assertEquals(400, tooMany.statusCode(), () -> "selling 21 laptops with 20 in stock: " + tooMany.body());
            assertTrue(tooMany.body().contains("insufficientStock"), tooMany::body);

            JsonNode draft = send("POST", company + "/invoices", sale("DRAFT", 2, 2));
            invoice = id(draft);
            expectSaleAmounts(draft);
            assertTrue(draft.path("ncf").isNull(), () -> "a draft must not use up an NCF: " + draft.path("ncf"));
            expectStock("laptops", laptop, 20);
            expectStock("mice", mouse, 50);
        });
    }

    void step5IssueInvoice() {
        step("Step 5, the invoice is issued", () -> {
            JsonNode draft = send("GET", company + "/invoices/" + invoice, null);
            var body = sale("ISSUED", 2, 2);
            body.put("version", draft.path("version").asLong());
            JsonNode issued = send("PUT", company + "/invoices/" + invoice, body);
            expect("invoice status", "ISSUED", issued.at("/status"));
            expect("NCF", SALE_NCF, issued.at("/ncf"));
            expectSaleAmounts(issued);

            JsonNode report = send("GET", company + "/reports/607?month=" + month, null);
            assertEquals(1, report.path("rows").size(), "lines in the 607");
            JsonNode row = report.at("/rows/0");
            expect("607 NCF", SALE_NCF, row.at("/ncf"));
            expect("607 customer", customerTaxId, row.at("/taxId"));
            expect("607 amount", SALE_NET, row.at("/amount"));
            expect("607 ITBIS", SALE_ITBIS, row.at("/itbis"));
            expect("607 sold on credit", SALE_TOTAL, row.at("/paymentForms/credit"));
            assertEquals(0, row.path("problems").size(), () -> "607 problems: " + row.path("problems"));
            expect("607 total invoiced", SALE_NET, report.at("/totals/invoiced"));
            expect("607 total ITBIS", SALE_ITBIS, report.at("/totals/itbis"));
            expectFileLine("607", SALE_NCF, SALE_NET, SALE_ITBIS);

            E2EHttp.await("the invoice's email", () -> !E2EHttp.messagesTo(mailpit, customerEmail).isEmpty());
            var messages = E2EHttp.messagesTo(mailpit, customerEmail);
            assertEquals(1, messages.size(), "emails to the customer");
            String text = E2EHttp.messageText(mailpit, messages.getFirst().path("ID").asText());
            for (String shown : List.of(SALE_NCF, "91,800.00", "16,524.00", "108,324.00")) {
                assertTrue(text.contains(shown), () -> "the email does not show " + shown + ":\n" + text);
            }
        });
    }

    void step6StockGoesOut() {
        step("Step 6, the stock goes out", () -> {
            awaitStock("laptops", laptop, 18);
            awaitStock("mice", mouse, 48);
        });
    }

    void step7Receivable() {
        step("Step 7, the receivable", () -> {
            JsonNode receivable = send("GET", company + "/receivables/" + invoice, null);
            expect("receivable total", SALE_TOTAL, receivable.at("/total"));
            expect("receivable balance", SALE_TOTAL, receivable.at("/balance"));
            expect("receivable status", "PENDING", receivable.at("/paymentStatus"));
            expect("receivable due date", dueDate.toString(), receivable.at("/dueDate"));

            JsonNode paid = collect(invoice, SALE_TOTAL, SALE_WITHHELD);
            expect("balance after paying", NONE, paid.at("/balance"));
            expect("status after paying", "PAID", paid.at("/paymentStatus"));
            expect("ITBIS withheld by the customer", SALE_WITHHELD, paid.at("/itbisWithheld"));
        });
    }

    void step9MonthlyTaxReturn() {
        step("Step 9, the IT-1 at month end", () -> {
            JsonNode sales = send("GET", company + "/reports/it1/sales?month=" + month, null);
            assertEquals(1, sales.at("/fiscalCredit/count").asInt(), "invoices with tax credit in the IT-1");
            expect("IT-1 sales with tax credit", SALE_NET, sales.at("/fiscalCredit/amount"));
            expect("IT-1 sales taxed at 18 %", SALE_NET, sales.at("/taxed18"));
            expect("IT-1 ITBIS charged", SALE_ITBIS, sales.at("/itbis"));
            expect("IT-1 ITBIS withheld by customers", SALE_WITHHELD, sales.at("/itbisWithheld"));

            JsonNode purchases = send("GET", company + "/reports/it1/purchases?month=" + month, null);
            expect("IT-1 deductible ITBIS of goods", PURCHASE_ITBIS, purchases.at("/deductible/goods"));
            expect("IT-1 deductible ITBIS of services", NONE, purchases.at("/deductible/services"));
            expect("IT-1 ITBIS left out", NONE, purchases.at("/leftOut"));
        });
    }

    /** Apart from the numbered steps, and after the reports, because it adds another invoice to the month. */
    void collectionInTwoPayments() {
        step("Collection: 100,000 paid in two parts", () -> {
            JsonNode issued = send("POST", company + "/invoices",
                saleOf("ISSUED", List.of(line(advice, 1, "100000.00", true))));
            expect("invoice total", "100000.00", issued.at("/totals/total"));

            JsonNode first = collect(id(issued), "40000.00", null);
            expect("balance after paying 40,000", "60000.00", first.at("/balance"));
            expect("status after paying 40,000", "PARTIAL", first.at("/paymentStatus"));

            JsonNode second = collect(id(issued), "60000.00", null);
            expect("balance after paying 60,000", NONE, second.at("/balance"));
            expect("status after paying 60,000", "PAID", second.at("/paymentStatus"));
        });
    }

    /** Golden case "Stock by warehouse". Also after the reports, because it adds documents to the month. */
    void stockByWarehouse() {
        step("Stock by warehouse", () -> {
            String mainWarehouseId = send("GET", company + "/warehouses", null).at("/0/id").asText();
            String branchWarehouseId = id(send("POST", company + "/warehouses",
                fields("code", "ALM-02", "name", "Sucursal")));
            String printer = goods("Printer", "5000.00", "8000.00", "0");
            buy(printer, 30, null, "B0100000043");
            buy(printer, 15, branchWarehouseId, "B0100000044");
            awaitLevel(printer, mainWarehouseId, 30);
            awaitLevel(printer, branchWarehouseId, 15);
            expectStock("printers", printer, 45);

            JsonNode sold = send("POST", company + "/invoices", from(null, printer, 3));
            expect("warehouse of a sale that does not say it", mainWarehouseId, sold.at("/warehouseId"));
            awaitLevel(printer, mainWarehouseId, 27);
            awaitLevel(printer, branchWarehouseId, 15);
            expectStock("printers", printer, 42);

            var tooMany = call("POST", company + "/invoices", from(branchWarehouseId, printer, 16));
            assertEquals(400, tooMany.statusCode(), () -> "selling 16 from a warehouse with 15: " + tooMany.body());

            JsonNode fromB = send("POST", company + "/invoices", from(branchWarehouseId, printer, 2));
            awaitLevel(printer, branchWarehouseId, 13);
            send("POST", company + "/invoices/" + id(fromB) + "/credit-notes", fields("reason", "Devolución",
                "restock", true, "invoiceVersion", fromB.path("version").asLong(),
                "lines", List.of(fields("line", 0, "quantity", "2"))));
            awaitLevel(printer, branchWarehouseId, 15);
            awaitLevel(printer, mainWarehouseId, 27);
            expectStock("printers", printer, 42);
        });
    }

    /** The company sells what it has not recorded yet, and the purchase covers it. */
    void sellingWithoutStock() {
        step("Selling without stock", () -> {
            String scanner = goods("Scanner", "5000.00", "8000.00", "2");
            var rejected = call("POST", company + "/invoices", from(null, scanner, 5));
            assertEquals(400, rejected.statusCode(), () -> "selling 5 scanners with 2 in stock: " + rejected.body());

            var settings = (ObjectNode) send("GET", company + "/settings", null);
            settings.remove(List.of("companyId", "updatedAt", "updatedBy"));
            ((ObjectNode) settings.get("inventory")).put("allowNegativeStock", true);
            send("PUT", company + "/settings", settings);

            send("POST", company + "/invoices", from(null, scanner, 5));
            awaitStock("scanners", scanner, -3);
            buy(scanner, 10, null, "B0100000045");
            awaitStock("scanners", scanner, 7);
        });
    }

    /** A T-shirt with 3 sizes and 2 colors: six items, each one with its own stock. */
    void productVariants() {
        step("Product variants", () -> {
            String shirt = goods("T-shirt", "4000.00", "8000.00", "0");
            var sizes = List.of("S", "M", "L");
            var colors = List.of("Red", "Blue");
            var combinations = sizes.stream().flatMap(size -> colors.stream()
                .map(color -> fields("values", List.of(size, color), "initialStock", "5"))).toList();
            var body = fields("attributes", List.of(fields("name", "Size", "values", sizes), fields("name", "Color", "values", colors)),
                "variants", combinations, "trackInventory", true, "tracking", "NONE", "minStock", "0");

            body.put("version", send("GET", company + "/products/" + laptop, null).path("version").asLong());
            var inUse = call("POST", company + "/products/" + laptop + "/variants", body);
            assertEquals(400, inUse.statusCode(), () -> "variants of an item with documents: " + inUse.body());

            body.put("version", send("GET", company + "/products/" + shirt, null).path("version").asLong());
            send("POST", company + "/products/" + shirt + "/variants", body);
            JsonNode variants = send("GET", company + "/products?parentId=" + shirt, null).path("items");
            assertEquals(6, variants.size(), "variants of the T-shirt");

            send("POST", company + "/invoices", from(null, id(variants.get(0)), 2));
            awaitStock("units of the variant sold", id(variants.get(0)), 3);
            for (int i = 1; i < variants.size(); i++) expectStock("units of another variant", id(variants.get(i)), 5);

            var parentSold = call("POST", company + "/invoices", from(null, shirt, 1));
            assertEquals(400, parentSold.statusCode(), () -> "selling the parent: " + parentSold.body());
            assertTrue(parentSold.body().contains("productHasVariants"), parentSold::body);
            for (JsonNode sellable : send("GET", company + "/products?variants=SELLABLE&size=100", null).path("items")) {
                assertNotEquals(shirt, id(sellable), "the parent among the items that can be sold");
            }
        });
    }

    /** 10 % less from ten laptops: the ninth still costs the same, and what the customer's list says is what the invoice charges. */
    void priceLists() {
        step("Price lists", () -> {
            String notebook = goods("Notebook", "35000.00", "45000.00", "0");
            send("POST", company + "/price-lists", fields("name", "Corporate", "active", true,
                "customerCategories", List.of("CORPORATE"),
                "items", List.of(fields("productId", notebook, "percent", "-10", "minQuantity", "10"))));

            for (var expected : Map.of(9, "45000.00", 10, "40500.00").entrySet()) {
                int units = expected.getKey();
                JsonNode prices = send("POST", company + "/invoices/prices", fields("customerId", customer, "date", today.toString(),
                    "lines", List.of(fields("productId", notebook, "quantity", String.valueOf(units)))));
                assertEquals(units < 10 ? "" : expected.getValue(), prices.path(0).path("unitPrice").asText(), "price before saving");

                JsonNode line = send("POST", company + "/invoices", saleOf("DRAFT", List.of(line(notebook, units, "1.00", false))))
                    .path("lines").path(0);
                assertEquals(expected.getValue(), line.path("unitPrice").asText(), units + " notebooks");
                assertEquals(units < 10 ? "null" : "Corporate", line.path("priceListName").asText("null"), "list of the line");
            }

            Map<String, Object> agreed = line(notebook, 10, "38000.00", false);
            agreed.put("manualPrice", true);
            JsonNode line = send("POST", company + "/invoices", saleOf("DRAFT", List.of(agreed))).path("lines").path(0);
            assertEquals("38000.00", line.path("unitPrice").asText(), "price set by hand");
            assertEquals("40500.00", line.path("originalPrice").asText(), "price it replaces");
        });
    }

    /** Water bought in boxes of 12 and sold by the box or by the bottle. */
    void unitConversions() {
        step("Unit conversions", () -> {
            String boxCode = "746000000012";
            String bottleCode = "746000000001";
            String water = id(send("POST", company + "/products", fields("type", "PRODUCT", "name", "Water",
                "categoryId", category("TECHNOLOGY"), "unit", "UNIT", "barcode", bottleCode, "cost", "90.00", "price", "150.00",
                "taxRate", "18.00", "taxExempt", false, "trackInventory", true, "initialStock", "0", "minStock", "0", "status", "ACTIVE",
                "availableForSale", true, "availableForPurchase", true, "units", List.of(fields("unit", "BOX", "factor", "12",
                    "barcode", boxCode, "forPurchase", true, "forSale", true)))));

            send("POST", company + "/purchases", fields("type", "PURCHASE", "supplierId", supplier, "status", "REGISTERED",
                "documentDate", today.toString(), "receiptType", "CREDITO_FISCAL", "ncf", "B0100000046", "paymentCondition", "CREDIT",
                "dueDate", dueDate.toString(), "receptionStatus", "COMPLETE", "lines", List.of(fields("productId", water,
                    "unit", "BOX", "quantity", "2", "unitCost", "1200.00", "itbisRate", "18.00"))));
            awaitStock("bottles after buying 2 boxes", water, 24);
            // 24 bottles at 100.00
            expect("value of the bottles", "2400.00", send("GET", company + "/products/" + water, null).at("/stockValue"));

            for (String code : List.of(boxCode, bottleCode)) {
                JsonNode found = send("GET", company + "/products?code=" + code, null).path("items");
                assertEquals(1, found.size(), "items with the code " + code);
                assertEquals(water, id(found.get(0)), "item with the code " + code);
                expect("code of the box", boxCode, found.get(0).at("/units/0/barcode"));
            }

            Map<String, Object> box = line(water, 1, "1.00", false);
            box.put("unit", "BOX");
            JsonNode sold = send("POST", company + "/invoices", saleOf("ISSUED", List.of(box))).path("lines").path(0);
            expect("unit of the line", "BOX", sold.at("/unit"));
            expect("price of the box", "1800.00", sold.at("/unitPrice"));
            awaitStock("bottles after selling a box", water, 12);

            send("POST", company + "/invoices", saleOf("ISSUED", List.of(line(water, 1, "1.00", false))));
            awaitStock("bottles after selling one", water, 11);

            var tooMany = call("POST", company + "/invoices", saleOf("DRAFT", List.of(fields("productId", water, "unit", "PACKAGE",
                "quantity", "1", "unitPrice", "1.00", "itbisRate", "18.00"))));
            assertEquals(400, tooMany.statusCode(), () -> "selling in a unit it does not have: " + tooMany.body());
            assertTrue(tooMany.body().contains("unitNotSold"), tooMany::body);
        });
    }

    private void buy(String product, int units, String warehouse, String ncf) throws Exception {
        var body = fields("type", "PURCHASE", "supplierId", supplier, "status", "REGISTERED",
            "documentDate", today.toString(), "receiptType", "CREDITO_FISCAL", "ncf", ncf, "paymentCondition", "CREDIT",
            "dueDate", dueDate.toString(), "receptionStatus", "COMPLETE", "lines", List.of(fields("productId", product,
                "quantity", String.valueOf(units), "unitCost", "5000.00", "itbisRate", "18.00")));
        if (warehouse != null) body.put("warehouseId", warehouse);
        send("POST", company + "/purchases", body);
    }

    private Map<String, Object> from(String warehouse, String product, int units) {
        var body = saleOf("ISSUED", List.of(line(product, units, "8000.00", false)));
        if (warehouse != null) body.put("warehouseId", warehouse);
        return body;
    }

    private BigDecimal level(String product, String warehouse) throws Exception {
        for (JsonNode item : send("GET", company + "/inventory/levels?warehouseId=" + warehouse, null).path("items")) {
            if (item.path("productId").asText().equals(product)) return new BigDecimal(item.path("onHand").asText());
        }
        return BigDecimal.ZERO;
    }

    private void awaitLevel(String product, String warehouse, int units) throws Exception {
        E2EHttp.await(units + " units in the warehouse " + warehouse,
            () -> level(product, warehouse).compareTo(BigDecimal.valueOf(units)) == 0);
    }

    // ---- Steps that fail --------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Body { void run() throws Exception; }

    private void step(String name, Body body) {
        Assumptions.assumeTrue(brokenStep == null, () -> "Not run because this failed: " + brokenStep);
        try {
            body.run();
        } catch (TestAbortedException exception) {
            throw exception;
        } catch (Exception | AssertionError throwable) {
            brokenStep = name;
            throw new AssertionError(name + ": " + throwable.getMessage(), throwable);
        }
    }

    // ---- What a sale or a collection sends ----------------------------------------------------------------------------

    /** Body of a call: name, value, name, value... */
    static Map<String, Object> fields(Object... namesAndValues) {
        var body = new LinkedHashMap<String, Object>();
        for (int i = 0; i < namesAndValues.length; i += 2) body.put((String) namesAndValues[i], namesAndValues[i + 1]);
        return body;
    }

    /** One of the categories every company starts with. */
    private String category(String systemCode) throws Exception {
        for (JsonNode category : send("GET", company + "/product-categories", null)) {
            if (systemCode.equals(category.path("systemCode").asText())) return id(category);
        }
        throw new AssertionError("No category " + systemCode);
    }

    private String goods(String name, String cost, String price, String stock) throws Exception {
        return id(send("POST", company + "/products", fields(
            "type", "PRODUCT", "name", name, "categoryId", category("TECHNOLOGY"),
            "unit", "UNIT", "cost", cost, "price", price,
            "taxRate", "18.00", "taxExempt", false, "trackInventory", true,
            "status", "ACTIVE", "availableForSale", true,
            "availableForPurchase", true, "initialStock", stock, "minStock", "0")));
    }

    private Map<String, Object> sale(String status, int laptops, int mice) {
        return saleOf(status, List.of(line(laptop, laptops, "45000.00", false), line(mouse, mice, "900.00", false)));
    }

    private Map<String, Object> saleOf(String status, List<Map<String, Object>> lines) {
        return fields("customerId", customer, "receiptType", "CREDITO_FISCAL", "issueDate", today.toString(),
            "paymentCondition", "CREDIT", "dueDate", dueDate.toString(), "status", status, "lines", lines);
    }

    private static Map<String, Object> line(String product, int quantity, String price, boolean exempt) {
        return fields("productId", product, "quantity", String.valueOf(quantity), "unitPrice", price,
            "discountPercent", "0.00", "itbisRate", exempt ? "0.00" : "18.00", "itbisExempt", exempt);
    }

    private JsonNode collect(String invoiceId, String amount, String itbisWithheld) throws Exception {
        long version = send("GET", company + "/receivables/" + invoiceId, null).path("invoiceVersion").asLong();
        var body = fields("amount", amount, "paymentDate", today.toString(),
            "method", "TRANSFER", "account", bank, "reference", "TRF-E2E", "invoiceVersion", version);
        if (itbisWithheld != null) body.put("itbisWithheld", itbisWithheld);
        return send("POST", company + "/invoices/" + invoiceId + "/payments", body);
    }

    // ---- Checks -------------------------------------------------------------------------------------------------------

    private static void expect(String what, String expected, JsonNode actual) {
        assertEquals(expected, actual.isMissingNode() ? "(absent)" : actual.asText(), what);
    }

    private static void expectSaleAmounts(JsonNode invoice) {
        expect("invoice subtotal", SALE_NET, invoice.at("/totals/subtotal"));
        expect("invoice ITBIS", SALE_ITBIS, invoice.at("/totals/itbis"));
        expect("invoice total", SALE_TOTAL, invoice.at("/totals/total"));
    }

    /** The file sent to the DGII has one line, with the receipt and its amounts. */
    private void expectFileLine(String report, String ncf, String net, String itbis) throws Exception {
        JsonNode file = send("GET", company + "/reports/" + report + "/file?month=" + month, null);
        assertEquals(1, file.path("records").asInt(), report + " file: records");
        var fields = List.of(file.path("content").asText().split("\r\n")[1].split("\\|", -1));
        for (String value : List.of(ncf, net, itbis)) {
            assertTrue(fields.contains(value), () -> report + " file: missing " + value + " in " + fields);
        }
    }

    private BigDecimal stock(String product) throws Exception {
        return new BigDecimal(send("GET", company + "/products/" + product, null).path("currentStock").asText());
    }

    private void expectStock(String what, String product, int units) throws Exception {
        assertEquals(0, stock(product).compareTo(BigDecimal.valueOf(units)),
            what + " in stock: expected " + units + " but there are " + stock(product));
    }

    /** The stock moves a moment after the document, through Kafka. */
    private void awaitStock(String what, String product, int units) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(60).toNanos();
        while (stock(product).compareTo(BigDecimal.valueOf(units)) != 0 && System.nanoTime() < deadline) Thread.sleep(250);
        expectStock(what, product, units);
    }

    // ---- Calls to the gateway -----------------------------------------------------------------------------------------

    private static String id(JsonNode data) {
        return data.path("id").asText();
    }

    /** The {@code data} of a call that must succeed. */
    private JsonNode send(String method, String path, Object body) throws Exception {
        var response = call(method, path, body);
        assertEquals(2, response.statusCode() / 100,
            () -> method + " " + path + " answered " + response.statusCode() + ": " + response.body());
        return JSON.readTree(response.body()).path("data");
    }

    private HttpResponse<String> call(String method, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(gateway + path)).header("Authorization", "Bearer " + token);
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        if (method.equals("POST")) request.header("Idempotency-Key", UUID.randomUUID().toString());
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
