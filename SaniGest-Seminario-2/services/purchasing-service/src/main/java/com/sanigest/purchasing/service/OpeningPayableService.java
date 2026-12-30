package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.ImportResult;
import com.sanigest.purchasing.dtos.OpeningPayable;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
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

    static final String NOT_FOUND = "El saldo inicial no existe en la empresa";
    static final String HAS_PAYMENTS = "El saldo inicial ya tiene pagos y no se puede eliminar";
    static final String UNKNOWN_TAX_ID = "No hay un proveedor con este documento. Regístralo antes";
    static final String UNKNOWN_NAME = "No hay un proveedor con este nombre. Regístralo antes";
    static final String AMBIGUOUS_NAME = "Hay varios proveedores con este nombre. Indica su cédula o RNC";

    private final PurchaseRepository purchases;
    private final SupplierRepository suppliers;

    public OpeningPayableService(PurchaseRepository purchases, SupplierRepository suppliers) {
        this.purchases = purchases;
        this.suppliers = suppliers;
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
            rows.stream().filter(row -> row.supplierTaxId() == null).map(row -> lower(row.supplierName())).toList());
        var supplierOf = ImportRows.map(rows, row -> supplierOf(row, found));
        if (!validateOnly) purchases.lock("import-opening-payables-" + companyId);
        var seen = purchases.findByStatusAndNumbers(companyId, PurchaseStatus.OPENING_BALANCE,
                rows.stream().map(row -> lower(row.number())).toList())
            .stream().map(p -> key(p.getSupplierId(), p.getNumber())).collect(Collectors.toSet());
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<Purchase>();
        for (int i = 0; i < rows.size(); i++) {
            var supplier = supplierOf.get(i);
            if (seen.add(key(supplier.getId(), rows.get(i).number()))) {
                added.add(Purchase.openingBalance(companyId, rows.get(i), supplier, actorId));
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) purchases.saveAllAndFlush(added);
        return new ImportResult(added.size(), existing);
    }

    /** With the row locked: a simultaneous payment prevents it or, if it arrives later, no longer finds it. */
    @Transactional
    public void delete(long companyId, UUID purchaseId, Set<PurchaseType> visibleTypes) {
        var purchase = purchases.findByCompanyIdAndIdForUpdate(companyId, purchaseId).filter(Purchase::isOpeningBalance)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
        if (!visibleTypes.contains(purchase.getType())) throw PayableFacade.denied();
        if (purchase.getBalance().compareTo(purchase.getTotal()) != 0) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, HAS_PAYMENTS);
        }
        purchases.delete(purchase);
    }

    private static Supplier supplierOf(OpeningPayable row, List<Supplier> found) {
        if (row.supplierTaxId() != null) {
            return found.stream().filter(s -> row.supplierTaxId().equals(s.getTaxId())).findFirst()
                .orElseThrow(() -> invalid("supplierTaxId", UNKNOWN_TAX_ID));
        }
        var named = found.stream().filter(s -> s.getName().equalsIgnoreCase(row.supplierName())).toList();
        if (named.isEmpty()) throw invalid("supplierName", UNKNOWN_NAME);
        if (named.size() > 1) throw invalid("supplierName", AMBIGUOUS_NAME);
        return named.getFirst();
    }

    private static ServiceException invalid(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }

    private static String key(UUID supplierId, String number) {
        return supplierId + "|" + lower(number);
    }

    private static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }
}
