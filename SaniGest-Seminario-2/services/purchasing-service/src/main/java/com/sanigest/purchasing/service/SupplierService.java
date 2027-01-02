package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.dtos.summary.SupplierBalance;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.sort.SupplierSort;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.SupplierErrors;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.facade.SupplierFacade;
import com.sanigest.purchasing.utils.specification.SupplierSpecifications;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of suppliers. It makes no remote calls: {@link SupplierFacade} resolves identity and authorization before
 * opening the transaction.
 */
@Service
public class SupplierService {

    private final SupplierRepository repository;
    private final PurchaseRepository purchases;
    private final DocumentAuditOutbox auditOutbox;

    public SupplierService(SupplierRepository repository, PurchaseRepository purchases,
            DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.purchases = purchases;
        this.auditOutbox = auditOutbox;
    }

    /**
     * The previous check gives a clear message in the usual case; the partial unique index
     * {@code uk_suppliers_company_tax_id} is the guarantee against two concurrent creations with the same
     * document.
     */
    @Transactional
    public Supplier create(CreateSupplierCommand command, UUID actorId) {
        if (command.taxId() != null && repository.existsByCompanyIdAndTaxId(command.companyId(), command.taxId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierErrors.DUPLICATE_TAX_ID);
        }
        var supplier = save(Supplier.create(command, actorId));
        auditOutbox.appendCreated(supplier, actorId);
        return supplier;
    }

    /**
     * Creation of several suppliers in one transaction, skipping the ones that already exist with the same document
     * (required on creation: {@code SupplierPolicy}). One repeated within {@code rows} is recorded once. A company's
     * imports are serialized: repeating one that has not finished yet does not duplicate either.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, List<CreateSupplierCommand> rows, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) {
            purchases.lock("import-suppliers-" + companyId);
        }
        var taxIds = repository.findByCompanyIdAndTaxIdIn(companyId,
                rows.stream().map(CreateSupplierCommand::taxId).toList()).stream()
            .map(Supplier::getTaxId).collect(Collectors.toCollection(HashSet::new));
        var existing = new ArrayList<Integer>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (!taxIds.add(row.taxId())) {
                existing.add(i);
            } else if (!validateOnly) {
                create(row, actorId);
            }
        }
        return new ImportResult(rows.size() - existing.size(), existing);
    }

    @Transactional(readOnly = true)
    public Supplier get(long companyId, UUID supplierId) {
        return repository.findByCompanyIdAndId(companyId, supplierId).orElseThrow(SupplierErrors::notFound);
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. A save without changes neither
     * writes nor raises the version. The immediate flush detects here a document recorded at the same time by another
     * transaction and leaves the new version and date in the returned entity.
     */
    @Transactional
    public Supplier update(UpdateSupplierCommand command, UUID actorId) {
        var values = command.values();
        var supplier = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.supplierId())
            .orElseThrow(SupplierErrors::notFound);
        if (supplier.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierErrors.VERSION_CONFLICT);
        }
        if (values.taxId() != null && repository.existsByCompanyIdAndTaxIdAndIdNot(command.companyId(), values.taxId(),
                command.supplierId())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierErrors.DUPLICATE_TAX_ID);
        }
        var before = AuditSnapshotMapper.of(supplier);
        supplier.update(values);
        var saved = save(supplier);
        auditOutbox.appendUpdated(before, saved, actorId);
        return saved;
    }

    private Supplier save(Supplier supplier) {
        try {
            return repository.saveAndFlush(supplier);
        } catch (DataIntegrityViolationException exception) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierErrors.DUPLICATE_TAX_ID);
        }
    }

    /**
     * What is owed to the supplier in payables of the {@code visible} types; {@code null} if they cannot see any.
     */
    @Transactional(readOnly = true)
    public BigDecimal getOutstandingBalance(long companyId, UUID supplierId, Set<PurchaseType> visible) {
        return getOutstandingBalance(companyId, List.of(supplierId), visible).apply(supplierId);
    }

    /** A single query for the whole page. */
    private Function<UUID, BigDecimal> getOutstandingBalance(long companyId, List<UUID> supplierIds,
        Set<PurchaseType> visible) {
        if (visible.isEmpty()) return id -> null;
        Map<UUID, BigDecimal> balances = supplierIds.isEmpty() ? Map.of()
            : purchases.outstandingBySupplier(companyId, supplierIds, visible).stream()
                .collect(Collectors.toMap(SupplierBalance::supplierId, SupplierBalance::outstanding));
        return id -> PurchaseCalculator.roundToCents(balances.getOrDefault(id, BigDecimal.ZERO));
    }

    /**
     * Page of the list, already converted with {@code mapper} within the transaction. The {@code id} breaks ties in the
     * order so that pagination is stable between pages.
     *
     * @param visible accounts payable types the balance adds up; empty ⇒ the balance reaches {@code mapper} as
     * {@code null}
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(SupplierQuery query, Set<PurchaseType> visible,
            BiFunction<Supplier, BigDecimal, T> mapper) {
        Sort sort = query.sort() == SupplierSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(SupplierSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        var balances = getOutstandingBalance(query.companyId(), page.map(Supplier::getId).getContent(), visible);
        return PageResult.of(page, supplier -> mapper.apply(supplier, balances.apply(supplier.getId())));
    }
}
