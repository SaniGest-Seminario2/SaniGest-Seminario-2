package com.sanigest.purchasing.service;

import com.sanigest.purchasing.dtos.PurchasesIt1;
import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.policy.PurchasesIt1Policy;
import com.sanigest.purchasing.policy.Report606Policy;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.time.YearMonth;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lee lo que afecta al 606 y al IT-1 de un mes; las reglas están en {@link Report606Policy} y {@link PurchasesIt1Policy}. */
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
    public Report606 report(long companyId, YearMonth month, String companyTaxId) {
        return Report606Policy.build(month, companyTaxId, source(companyId, month));
    }

    /** @param companyTaxId sin él, los gastos menores no van en el 606 ni se deducen */
    @Transactional(readOnly = true)
    public PurchasesIt1 it1(long companyId, YearMonth month, String companyTaxId) {
        var source = source(companyId, month);
        return PurchasesIt1Policy.build(Report606Policy.build(month, companyTaxId, source), source);
    }

    private Report606Policy.Source source(long companyId, YearMonth month) {
        var from = month.atDay(1);
        var to = month.atEndOfMonth();
        var found = purchases.findByCompanyIdAndStatusAndDocumentDateBetween(companyId, PurchaseStatus.REGISTERED, from, to)
            .stream().collect(Collectors.toMap(Purchase::getId, Function.identity()));
        var paid = payments.findByCompanyIdAndPaymentDateBetween(companyId, from, to);
        var noted = notes.findByCompanyIdAndNoteDateBetween(companyId, from, to);
        // Pagos y notas de este mes sobre comprobantes de otro.
        var others = new HashSet<UUID>();
        paid.forEach(p -> others.add(p.getPurchaseId()));
        noted.forEach(n -> others.add(n.getPurchaseId()));
        others.removeAll(found.keySet());
        if (!others.isEmpty()) {
            purchases.findByCompanyIdAndIdIn(companyId, others).forEach(p -> found.put(p.getId(), p));
        }
        var supplierIds = found.values().stream().map(Purchase::getSupplierId).collect(Collectors.toSet());
        var bySupplier = suppliers.findByCompanyIdAndIdIn(companyId, supplierIds).stream()
            .collect(Collectors.toMap(Supplier::getId, Function.identity()));
        int drafts = purchases.countByCompanyIdAndStatusAndDocumentDateBetween(companyId, PurchaseStatus.DRAFT, from, to);
        return new Report606Policy.Source(found.values(), paid, noted, bySupplier, drafts);
    }
}
