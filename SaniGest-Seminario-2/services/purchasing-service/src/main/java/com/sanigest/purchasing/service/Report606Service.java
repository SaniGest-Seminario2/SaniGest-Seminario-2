package com.sanigest.purchasing.service;

import com.sanigest.purchasing.dtos.report.PurchasesIt1;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.policy.PurchasesIt1Policy;
import com.sanigest.purchasing.policy.Report606Policy;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads what affects a month's 606 and IT-1; the rules are in {@link Report606Policy} and {@link PurchasesIt1Policy}. */
@Service
public class Report606Service {

    private final PurchaseRepository purchases;
    private final SupplierPaymentRepository payments;
    private final SupplierNoteRepository notes;
    private final SupplierRepository suppliers;

    public Report606Service(PurchaseRepository purchases, SupplierPaymentRepository payments, SupplierNoteRepository notes,
            SupplierRepository suppliers) {
        this.purchases = purchases;
        this.payments = payments;
        this.notes = notes;
        this.suppliers = suppliers;
    }

    @Transactional(readOnly = true)
    public Report606 buildReport(long companyId, YearMonth month, String companyTaxId) {
        return Report606Policy.build(month, companyTaxId, loadSource(companyId, month));
    }

    /** @param companyTaxId without it, minor expenses neither go in the 606 nor are deducted */
    @Transactional(readOnly = true)
    public PurchasesIt1 buildPurchasesIt1(long companyId, YearMonth month, String companyTaxId) {
        var source = loadSource(companyId, month);
        return PurchasesIt1Policy.build(Report606Policy.build(month, companyTaxId, source), source);
    }

    private Report606Policy.Source loadSource(long companyId, YearMonth month) {
        var from = month.atDay(1);
        var to = month.atEndOfMonth();
        var found = purchases.findByCompanyIdAndStatusAndDocumentDateBetween(companyId, PurchaseStatus.REGISTERED, from, to)
            .stream().collect(Collectors.toMap(Purchase::getId, Function.identity()));
        var paid = payments.findByCompanyIdAndPaymentDateBetween(companyId, from, to);
        var noted = notes.findByCompanyIdAndNoteDateBetween(companyId, from, to);
        // Splitting a note's ITBIS needs the earlier ones, which may be from another month.
        var noteHistory = noted.isEmpty() ? Map.<UUID, List<SupplierNote>>of()
            : notes.findByCompanyIdAndPurchaseIdInOrderByNumberAsc(companyId,
                noted.stream().map(SupplierNote::getPurchaseId).collect(Collectors.toSet())).stream()
                .collect(Collectors.groupingBy(SupplierNote::getPurchaseId));
        // This month's payments and notes on another month's documents.
        var others = new HashSet<UUID>();
        paid.forEach(supplierPayment -> others.add(supplierPayment.getPurchaseId()));
        noted.forEach(supplierNote -> others.add(supplierNote.getPurchaseId()));
        others.removeAll(found.keySet());
        if (!others.isEmpty()) {
            purchases.findByCompanyIdAndIdIn(companyId, others)
                .forEach(purchase -> found.put(purchase.getId(), purchase));
        }
        var supplierIds = found.values().stream().map(Purchase::getSupplierId).collect(Collectors.toSet());
        var bySupplier = suppliers.findByCompanyIdAndIdIn(companyId, supplierIds).stream()
            .collect(Collectors.toMap(Supplier::getId, Function.identity()));
        int drafts = purchases.countByCompanyIdAndStatusAndDocumentDateBetween(companyId, PurchaseStatus.DRAFT, from, to);
        return new Report606Policy.Source(found.values(), paid, noted, noteHistory, bySupplier, drafts);
    }
}
