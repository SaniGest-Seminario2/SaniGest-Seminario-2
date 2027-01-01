package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.query.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.status.RecurringInvoiceStatus;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.RecurringInvoiceErrors;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.repository.RecurringInvoiceRepository;
import com.sanigest.billing.utils.facade.RecurringInvoiceFacade;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of recurring invoices and creation of their drafts; no remote calls
 * ({@link RecurringInvoiceFacade} makes them first). The returned entities have their lines already
 * loaded.
 */
@Service
public class RecurringInvoiceService {

    private final RecurringInvoiceRepository repository;
    private final InvoiceService invoices;
    private final DocumentAuditOutbox auditOutbox;

    public RecurringInvoiceService(RecurringInvoiceRepository repository, InvoiceService invoices,
            DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.invoices = invoices;
        this.auditOutbox = auditOutbox;
    }

    /** @throws DuplicateIdempotencyKeyException if another simultaneous submission with the same key won */
    @Transactional
    public RecurringInvoice create(RecurringInvoiceCommand values, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID idempotencyKey, UUID actorId) {
        RecurringInvoice saved;
        try {
            saved = repository.saveAndFlush(RecurringInvoice.create(values, customer, products, idempotencyKey, actorId));
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        auditOutbox.append(Action.CREATED, DocumentSnapshot.empty(), saved, actorId);
        return saved;
    }

    @Transactional(readOnly = true)
    public Optional<RecurringInvoice> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(RecurringInvoiceService::withLinesLoaded);
    }

    @Transactional(readOnly = true)
    public RecurringInvoice get(long companyId, UUID id) {
        return withLinesLoaded(repository.findByCompanyIdAndId(companyId, id)
            .orElseThrow(RecurringInvoiceErrors::notFound));
    }

    /** From most recent to oldest; {@code mapper} is applied within the transaction. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(RecurringInvoiceQuery query, Function<RecurringInvoice, T> mapper) {
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        return PageResult.of(repository.findAll(RecurringInvoiceRepository.matching(query),
            PageRequest.of(query.page(), query.size(), sort)), mapper);
    }

    @Transactional
    public RecurringInvoice update(UUID id, long expectedVersion, RecurringInvoiceCommand values, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID actorId) {
        var recurring = lockRecurringInvoice(values.companyId(), id, expectedVersion);
        var before = AuditSnapshotMapper.of(recurring);
        recurring.update(values, customer, products);
        return saveUpdated(before, recurring, actorId);
    }

    /** @param paused {@code true} to stop invoicing; {@code false} to resume from today */
    @Transactional
    public RecurringInvoice changeStatus(long companyId, UUID id, long expectedVersion, boolean paused, LocalDate today,
            UUID actorId) {
        var recurring = lockRecurringInvoice(companyId, id, expectedVersion);
        if (recurring.getStatus() != (paused ? RecurringInvoiceStatus.ACTIVE : RecurringInvoiceStatus.PAUSED)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, RecurringInvoiceErrors.WRONG_STATUS);
        }
        var before = AuditSnapshotMapper.of(recurring);
        if (paused) recurring.pause();
        else recurring.resume(today);
        return saveUpdated(before, recurring, actorId);
    }

    private RecurringInvoice saveUpdated(DocumentSnapshot before, RecurringInvoice recurring, UUID actorId) {
        var saved = repository.saveAndFlush(recurring);
        auditOutbox.append(Action.UPDATED, before, saved, actorId);
        return withLinesLoaded(saved);
    }

    /** The active ones, of any company, whose date has come. */
    @Transactional(readOnly = true)
    public List<UUID> dueIds(LocalDate today, int max) {
        return repository.findDueIds(today, Limit.of(max));
    }

    /**
     * Creates the draft for the next date and moves forward, in the same transaction. After the service has been down
     * several dates are pending: each call creates one, with its own date. The audit log tells of the draft, not of the date
     * moving forward.
     *
     * @return {@code false} if there is nothing left to create (another instance did it, or it was paused)
     */
    @Transactional
    public boolean createDueDraft(UUID id, LocalDate today) {
        var recurring = repository.findByIdForUpdate(id).orElse(null);
        if (recurring == null || !recurring.isDueOn(today)) {
            return false;
        }
        recurring.invoicedAs(invoices.createDraft(recurring));
        repository.saveAndFlush(recurring);
        return true;
    }

    private RecurringInvoice lockRecurringInvoice(long companyId, UUID id, long expectedVersion) {
        var recurring = repository.findByCompanyIdAndIdForUpdate(companyId, id)
            .orElseThrow(RecurringInvoiceErrors::notFound);
        if (recurring.getVersion() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, RecurringInvoiceErrors.VERSION_CONFLICT);
        }
        return recurring;
    }

    private static RecurringInvoice withLinesLoaded(RecurringInvoice recurring) {
        recurring.getLines().size();
        return recurring;
    }
}
