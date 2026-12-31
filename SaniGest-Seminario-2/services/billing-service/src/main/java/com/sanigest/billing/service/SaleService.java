package com.sanigest.billing.service;

import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.SalePage;
import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.SaleSpecifications;
import com.sanigest.billing.repository.SaleTotalsQuery;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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

    /** Same message if it does not exist, if it belongs to another company, if it is a draft or if the id is not a UUID. */
    public static final String NOT_FOUND = "The sale does not exist in the company";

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
        return new SalePage<>(PageResult.of(page, mapper), totals.totals(query));
    }

    @Transactional(readOnly = true)
    public <T> T get(long companyId, UUID invoiceId, Function<Invoice, T> mapper) {
        return invoices.findByCompanyIdAndId(companyId, invoiceId)
            .filter(i -> i.getStatus() == InvoiceStatus.ISSUED)
            .map(mapper)
            .orElseThrow(SaleService::notFound);
    }

    static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
