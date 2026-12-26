package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.InvoiceRestMapper.domainName;
import static com.sanigest.gateway.mappers.InvoiceRestMapper.emptyToNull;
import static com.sanigest.gateway.mappers.InvoiceRestMapper.instant;

import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteStatus;
import com.sanigest.gateway.dtos.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.QuoteBody;
import com.sanigest.gateway.dtos.QuotePageBody;

/** Traducción REST ↔ gRPC de cotizaciones, con las convenciones de {@link InvoiceRestMapper}. */
public final class QuoteRestMapper {

    public static final String LIST_STATUSES = "OPEN, EXPIRED, REJECTED, INVOICED";
    /** Los que elige el usuario. */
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

    public static QuoteBody detail(QuoteResponse r) {
        return new QuoteBody(r.getId(), r.getCompanyId(), r.getNumber(), domainName(r.getStatus(), STATUS),
            r.getCustomerId(), r.getCustomerName(), emptyToNull(r.getCustomerTaxId()), r.getIssueDate(), r.getValidUntil(),
            emptyToNull(r.getNotes()), r.getLinesList().stream().map(InvoiceRestMapper::line).toList(),
            new InvoiceAmountsBody(r.getSubtotal(), r.getDiscount(), r.getItbis(), r.getTotal()),
            InvoiceRestMapper.reference(r.getInvoiceId(), r.getInvoiceNumber()), r.getVersion(), instant(r.getCreatedAt()),
            instant(r.getUpdatedAt()));
    }

    public static QuotePageBody quotes(ListQuotesResponse r) {
        var page = r.getPage();
        return new QuotePageBody(r.getQuotesList().stream().map(q -> new QuotePageBody.Item(q.getId(), q.getNumber(),
            domainName(q.getStatus(), STATUS), q.getCustomerName(), q.getIssueDate(), q.getValidUntil(), q.getTotal())).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
