package com.sanigest.billing.service;

import com.sanigest.billing.dtos.ImportResult;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opening balances: what customers already owed when starting to use SaniGest. They are stored with the invoices
 * ({@link InvoiceStatus#OPENING_BALANCE}) so that they are collected the same way, but they are not sales: they use
 * neither an NCF nor the plan's limit, and publish no events.
 */
@Service
public class OpeningReceivableService {

    static final String NOT_FOUND = "The opening balance does not exist in the company";
    static final String HAS_PAYMENTS = "The opening balance already has collections and cannot be deleted";

    private final InvoiceRepository invoices;

    public OpeningReceivableService(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /**
     * Records the rows in one transaction, skipping those that already exist: the same number for the same
     * customer. A company's imports are serialized: repeating one that has not finished yet does not duplicate
     * either.
     *
     * @param customers    each row's, in the same order
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, List<OpeningReceivable> rows, List<InvoiceCustomer> customers, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) invoices.lock("import-opening-receivables-" + companyId);
        var seen = invoices.findByStatusAndNumbers(companyId, InvoiceStatus.OPENING_BALANCE,
                rows.stream().map(row -> row.number().toLowerCase(Locale.ROOT)).toList())
            .stream().map(i -> key(i.getCustomerId(), i.getNumber())).collect(Collectors.toSet());
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<Invoice>();
        for (int i = 0; i < rows.size(); i++) {
            if (seen.add(key(customers.get(i).id(), rows.get(i).number()))) {
                added.add(Invoice.openingBalance(companyId, rows.get(i), customers.get(i), actorId));
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) invoices.saveAllAndFlush(added);
        return new ImportResult(added.size(), existing);
    }

    /** With the row locked: a simultaneous collection prevents it or, if it arrives later, no longer finds it. */
    @Transactional
    public void delete(long companyId, UUID invoiceId) {
        var invoice = invoices.findByCompanyIdAndIdForUpdate(companyId, invoiceId).filter(Invoice::isOpeningBalance)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
        if (invoice.getCollected().signum() != 0) throw new ServiceException(ErrorCode.ALREADY_EXISTS, HAS_PAYMENTS);
        invoices.delete(invoice);
    }

    private static String key(UUID customerId, String number) {
        return customerId + "|" + number.toLowerCase(Locale.ROOT);
    }
}
