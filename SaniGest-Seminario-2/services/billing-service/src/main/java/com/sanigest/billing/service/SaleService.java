package com.sanigest.billing.service;

import com.sanigest.billing.dtos.page.SalePage;
import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.exceptions.SaleErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.query.SaleTotalsQuery;
import com.sanigest.billing.utils.facade.SaleFacade;
import com.sanigest.billing.utils.specification.SaleSpecifications;
import com.sanigest.paging.PageResult;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales query: issued invoices, cash or credit. Read-only and without remote calls ({@link SaleFacade} resolves the
 * authorization). It reuses the invoices' table and repository: a sale is not another entity.
 */
@Service
public class SaleService {

    private final InvoiceRepository invoices;
    private final SaleTotalsQuery totals;

    public SaleService(InvoiceRepository invoices, SaleTotalsQuery totals) {
        this.invoices = invoices;
        this.totals = totals;
    }

    /** Page already converted within the transaction, plus the totals of the full filter. Stable order. */
    @Transactional(readOnly = true)
    public <T> SalePage<T> list(SaleQuery query, Function<Invoice, T> mapper) {
        Sort sort = switch (query.sort()) {
            case ISSUE_DATE_DESC -> Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
            case ISSUE_DATE_ASC -> Sort.by(Sort.Order.asc("issueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"));
            case TOTAL_DESC -> Sort.by(Sort.Order.desc("total"), Sort.Order.desc("issueDate"), Sort.Order.asc("id"));
        };
        var page = invoices.findAll(SaleSpecifications.matching(query), PageRequest.of(query.page(), query.size(), sort));
        return new SalePage<>(PageResult.of(page, mapper), totals.calculateTotals(query));
    }

    @Transactional(readOnly = true)
    public <T> T get(long companyId, UUID invoiceId, Function<Invoice, T> mapper) {
        return invoices.findByCompanyIdAndId(companyId, invoiceId)
            .filter(invoice -> invoice.getStatus() == InvoiceStatus.ISSUED)
            .map(mapper)
            .orElseThrow(SaleErrors::notFound);
    }
}
