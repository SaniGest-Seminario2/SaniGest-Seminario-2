package com.sanigest.gateway.mappers;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.gateway.dtos.ElectronicInvoiceBody;
import com.sanigest.gateway.dtos.InvoiceBody;
import com.sanigest.gateway.dtos.InvoiceLineBody;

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

    public record Line(String description, String quantity, @Nullable String unit, String unitPrice,
        String discountPercent, String itbisRate, boolean itbisExempt, String subtotal, String discount, String itbis,
        String total) {}

    public record Totals(String subtotal, String discount, String itbis, String selectiveTax, String otherTaxes,
        String legalTip, String total) {}

    public record Electronic(@Nullable String securityCode, @Nullable String qrUrl, @Nullable String signedAt,
        boolean simulated) {}

    /** Drafts and the invoices issued before it was stored do not say who issues them. */
    public static boolean needsCompany(InvoiceBody i) {
        return i.issuerName() == null;
    }

    /** @param company only if {@link #needsCompany} */
    public static InvoiceDocument document(InvoiceBody i, @Nullable CompanyResponse company) {
        var totals = i.totals();
        var taxes = i.taxes();
        return new InvoiceDocument(needsCompany(i) ? issuer(company) : issuer(i),
            new Customer(i.customerName(), i.customerTaxId()), i.number(), i.receiptType(), i.ncf(), i.ncfExpiresOn(),
            i.issueDate(), i.dueDate(), i.paymentCondition(), i.paymentMethod(), i.paymentReference(),
            i.lines().stream().map(InvoiceDocumentMapper::line).toList(),
            new Totals(totals.subtotal(), totals.discount(), totals.itbis(), taxes.selectiveTax(), taxes.otherTaxes(),
                taxes.legalTip(), totals.total()),
            i.notes(), i.electronic() == null ? null : electronic(i.electronic()));
    }

    private static Issuer issuer(InvoiceBody i) {
        var details = i.issuer();
        return details == null ? new Issuer(i.issuerName(), null, i.issuerTaxId(), null, null)
            : new Issuer(i.issuerName(), details.legalName(), i.issuerTaxId(),
                address(details.address(), details.municipality(), details.province()), details.email());
    }

    private static Issuer issuer(CompanyResponse c) {
        return new Issuer(c.getName(), text(c.getLegalName()), text(c.getTaxId()),
            address(c.getAddress(), c.getMunicipality(), c.getProvince()), text(c.getEmail()));
    }

    private static @Nullable String address(@Nullable String... parts) {
        return text(Stream.of(parts).filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(", ")));
    }

    private static @Nullable String text(@Nullable String value) {
        return InvoiceRestMapper.emptyToNull(value);
    }

    private static Line line(InvoiceLineBody l) {
        return new Line(l.productName(), l.quantity(), l.unit(), l.unitPrice(), l.discountPercent(), l.itbisRate(),
            l.itbisExempt(), l.subtotal(), l.discount(), l.itbis(), l.total());
    }

    private static Electronic electronic(ElectronicInvoiceBody e) {
        return new Electronic(e.securityCode(), e.qrUrl(), e.signedAt() == null ? null : e.signedAt().toString(),
            e.simulated());
    }
}
