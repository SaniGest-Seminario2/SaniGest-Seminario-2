package com.sanigest.gateway.mappers.quote;

import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.domainName;
import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.emptyToNull;
import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.toInstant;

import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteStatus;
import com.sanigest.gateway.dtos.invoice.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.quote.QuoteBody;
import com.sanigest.gateway.dtos.quote.QuotePageBody;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;

/** REST ↔ gRPC translation of quotes, with the conventions of {@link InvoiceRestMapper}. */
public final class QuoteRestMapper {

    public static final String LIST_STATUSES = "OPEN, EXPIRED, REJECTED, INVOICED";
    /** The ones the user chooses. */
    public static final String STATUSES = "OPEN, REJECTED";

    private static final String STATUS = "QUOTE_STATUS_";

    private QuoteRestMapper() {}

    public static QuoteStatus parseListStatus(String value) {
        return InvoiceRestMapper.parse(value, STATUS, QuoteStatus.class, QuoteStatus.QUOTE_STATUS_UNSPECIFIED);
    }

    public static QuoteStatus parseStatus(String value) {
        var status = parseListStatus(value);
        return status == QuoteStatus.QUOTE_STATUS_OPEN || status == QuoteStatus.QUOTE_STATUS_REJECTED ? status : null;
    }

    public static QuoteBody toDetail(QuoteResponse response) {
        return new QuoteBody(response.getId(), response.getCompanyId(), response.getNumber(),
            domainName(response.getStatus(), STATUS),
            response.getCustomerId(), response.getCustomerName(), emptyToNull(response.getCustomerTaxId()),
            response.getIssueDate(), response.getValidUntil(),
            emptyToNull(response.getNotes()), response.getLinesList().stream().map(InvoiceRestMapper::toLine).toList(),
            new InvoiceAmountsBody(response.getSubtotal(), response.getDiscount(), response.getItbis(),
                response.getTotal()),
            InvoiceRestMapper.toDocumentRef(response.getInvoiceId(), response.getInvoiceNumber()),
            response.getVersion(), toInstant(response.getCreatedAt()),
            toInstant(response.getUpdatedAt()));
    }

    public static QuotePageBody toQuotes(ListQuotesResponse response) {
        var page = response.getPage();
        return new QuotePageBody(response.getQuotesList().stream()
            .map(quoteSummary -> new QuotePageBody.Item(quoteSummary.getId(), quoteSummary.getNumber(),
            domainName(quoteSummary.getStatus(), STATUS), quoteSummary.getCustomerName(), quoteSummary.getIssueDate(),
            quoteSummary.getValidUntil(), quoteSummary.getTotal())).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
