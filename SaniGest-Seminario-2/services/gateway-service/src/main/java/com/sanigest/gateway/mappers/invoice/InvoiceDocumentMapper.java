package com.sanigest.gateway.mappers.invoice;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.gateway.dtos.invoice.ElectronicInvoiceBody;
import com.sanigest.gateway.dtos.invoice.InvoiceBody;
import com.sanigest.gateway.dtos.invoice.InvoiceLineBody;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * From an invoice to the data of document-service's {@code invoice} template ({@code app/documents/data.py}). An
 * example of the JSON, which both services test: {@code libraries/document-contract/samples/invoice.json}.
 */
public final class InvoiceDocumentMapper {

    private InvoiceDocumentMapper() {}

    public record InvoiceDocument(
        Issuer issuer,
        Customer customer,
        String number,
        String receiptType,
        @Nullable String ncf,
        @Nullable String ncfExpiresOn,
        String issueDate,
        @Nullable String dueDate,
        String paymentCondition,
        @Nullable String paymentMethod,
        @Nullable String paymentReference,
        List<Line> lines,
        Totals totals,
        @Nullable String notes,
        @Nullable Electronic electronic
    ) {}

    public record Issuer(String name, @Nullable String legalName, @Nullable String taxId, @Nullable String address,
        @Nullable String email) {}

    public record Customer(String name, @Nullable String taxId) {}

    public record Line(String description, List<String> serials, String quantity, @Nullable String unit,
        String unitPrice, String discountPercent, String itbisRate, boolean itbisExempt, String subtotal,
        String discount, String itbis, String total) {}

    public record Totals(String subtotal, String discount, String itbis, String selectiveTax, String otherTaxes,
        String legalTip, String total) {}

    public record Electronic(@Nullable String securityCode, @Nullable String qrUrl, @Nullable String signedAt,
        boolean simulated) {}

    /** Drafts and the invoices issued before it was stored do not say who issues them. */
    public static boolean needsCompany(InvoiceBody invoiceBody) {
        return invoiceBody.issuerName() == null;
    }

    /** @param company only if {@link #needsCompany} */
    public static InvoiceDocument toDocument(InvoiceBody invoiceBody, @Nullable CompanyResponse company) {
        var totals = invoiceBody.totals();
        var taxes = invoiceBody.taxes();
        return new InvoiceDocument(needsCompany(invoiceBody) ? toIssuer(company) : toIssuer(invoiceBody),
            new Customer(invoiceBody.customerName(), invoiceBody.customerTaxId()), invoiceBody.number(),
            invoiceBody.receiptType(), invoiceBody.ncf(), invoiceBody.ncfExpiresOn(),
            invoiceBody.issueDate(), invoiceBody.dueDate(), invoiceBody.paymentCondition(), invoiceBody.paymentMethod(),
            invoiceBody.paymentReference(),
            invoiceBody.lines().stream().map(InvoiceDocumentMapper::toLine).toList(),
            new Totals(totals.subtotal(), totals.discount(), totals.itbis(), taxes.selectiveTax(), taxes.otherTaxes(),
                taxes.legalTip(), totals.total()),
            invoiceBody.notes(), invoiceBody.electronic() == null ? null : toElectronic(invoiceBody.electronic()));
    }

    private static Issuer toIssuer(InvoiceBody invoiceBody) {
        var details = invoiceBody.issuer();
        return details == null ? new Issuer(invoiceBody.issuerName(), null, invoiceBody.issuerTaxId(), null, null)
            : new Issuer(invoiceBody.issuerName(), details.legalName(), invoiceBody.issuerTaxId(),
                joinAddress(details.address(), details.municipality(), details.province()), details.email());
    }

    private static Issuer toIssuer(CompanyResponse response) {
        return new Issuer(response.getName(), emptyToNull(response.getLegalName()), emptyToNull(response.getTaxId()),
            joinAddress(response.getAddress(), response.getMunicipality(), response.getProvince()),
            emptyToNull(response.getEmail()));
    }

    private static @Nullable String joinAddress(@Nullable String... parts) {
        return emptyToNull(Stream.of(parts).filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining(", ")));
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return InvoiceRestMapper.emptyToNull(value);
    }

    private static Line toLine(InvoiceLineBody invoiceLineBody) {
        return new Line(invoiceLineBody.productName(), invoiceLineBody.serials(), invoiceLineBody.quantity(),
            invoiceLineBody.unit(), invoiceLineBody.unitPrice(), invoiceLineBody.discountPercent(), invoiceLineBody.itbisRate(),
            invoiceLineBody.itbisExempt(), invoiceLineBody.subtotal(), invoiceLineBody.discount(),
            invoiceLineBody.itbis(), invoiceLineBody.total());
    }

    private static Electronic toElectronic(ElectronicInvoiceBody electronicInvoiceBody) {
        return new Electronic(electronicInvoiceBody.securityCode(), electronicInvoiceBody.qrUrl(),
            electronicInvoiceBody.signedAt() == null ? null : electronicInvoiceBody.signedAt().toString(),
            electronicInvoiceBody.simulated());
    }
}
