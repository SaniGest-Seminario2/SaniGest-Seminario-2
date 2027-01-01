package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.OpeningPayableErrors;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opening balances: what the company already owed when it started using SaniGest. They are stored next to the
 * purchases ({@link PurchaseStatus#OPENING_BALANCE}) so that they are paid the same way, but they are not
 * purchases: they neither move stock nor publish events.
 */
@Service
public class OpeningPayableService {

    private final PurchaseRepository purchases;
    private final SupplierRepository suppliers;
    private final DocumentAuditOutbox auditOutbox;

    public OpeningPayableService(PurchaseRepository purchases, SupplierRepository suppliers,
            DocumentAuditOutbox auditOutbox) {
        this.purchases = purchases;
        this.suppliers = suppliers;
        this.auditOutbox = auditOutbox;
    }

    /**
     * Records the rows in one transaction, skipping the ones that already exist: the same number from the same supplier.
     * A company's imports are serialized: repeating one that has not finished yet does not duplicate either. An inactive
     * supplier can also be owed money: it only has to exist.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, List<OpeningPayable> rows, UUID actorId, boolean validateOnly) {
        var found = suppliers.findMatching(companyId,
            rows.stream().map(OpeningPayable::supplierTaxId).filter(Objects::nonNull).toList(),
            rows.stream().filter(row -> row.supplierTaxId() == null).map(row -> toLowerCase(row.supplierName()))
            .toList());
        var supplierOf = ImportRows.map(rows, row -> supplierOf(row, found));
        if (!validateOnly) purchases.lock("import-opening-payables-" + companyId);
        var seen = purchases.findByStatusAndNumbers(companyId, PurchaseStatus.OPENING_BALANCE,
                rows.stream().map(row -> toLowerCase(row.number())).toList())
            .stream().map(purchase -> duplicateKey(purchase.getSupplierId(), purchase.getNumber()))
            .collect(Collectors.toSet());
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<Purchase>();
        for (int i = 0; i < rows.size(); i++) {
            var supplier = supplierOf.get(i);
            if (seen.add(duplicateKey(supplier.getId(), rows.get(i).number()))) {
                added.add(Purchase.openingBalance(companyId, rows.get(i), supplier, actorId));
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) {
            purchases.saveAllAndFlush(added);
            added.forEach(purchase -> auditOutbox.appendCreated(purchase, actorId));
        }
        return new ImportResult(added.size(), existing);
    }

    /** With the row locked: a simultaneous payment prevents it or, if it arrives later, no longer finds it. */
    @Transactional
    public void delete(long companyId, UUID purchaseId, Set<PurchaseType> visibleTypes, UUID actorId) {
        var purchase = purchases.findByCompanyIdAndIdForUpdate(companyId, purchaseId).filter(Purchase::isOpeningBalance)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, OpeningPayableErrors.NOT_FOUND));
        if (!visibleTypes.contains(purchase.getType())) throw PayableErrors.denied();
        if (purchase.getBalance().compareTo(purchase.getTotal()) != 0) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, OpeningPayableErrors.HAS_PAYMENTS);
        }
        auditOutbox.appendDeleted(purchase, actorId);
        purchases.delete(purchase);
    }

    private static Supplier supplierOf(OpeningPayable row, List<Supplier> found) {
        if (row.supplierTaxId() != null) {
            return found.stream().filter(supplier -> row.supplierTaxId().equals(supplier.getTaxId())).findFirst()
                .orElseThrow(() -> invalidArgument("supplierTaxId", OpeningPayableErrors.UNKNOWN_TAX_ID));
        }
        var named = found.stream().filter(supplier -> supplier.getName().equalsIgnoreCase(row.supplierName())).toList();
        if (named.isEmpty()) throw invalidArgument("supplierName", OpeningPayableErrors.UNKNOWN_NAME);
        if (named.size() > 1) throw invalidArgument("supplierName", OpeningPayableErrors.AMBIGUOUS_NAME);
        return named.getFirst();
    }

    private static ServiceException invalidArgument(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }

    private static String duplicateKey(UUID supplierId, String number) {
        return supplierId + "|" + toLowerCase(number);
    }

    private static String toLowerCase(String text) {
        return text.toLowerCase(Locale.ROOT);
    }
}
