package com.sanigest.billing.service;

import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.billing.dtos.CashFlow;
import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.VoidMovementCommand;
import com.sanigest.billing.entity.ManualMovement;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.repository.ManualMovementRepository;
import com.sanigest.billing.repository.MovementNumberSequence;
import com.sanigest.billing.repository.MovementRepository;
import com.sanigest.billing.repository.MovementSpecifications;
import com.sanigest.billing.repository.MovementSummaryQuery;
import com.sanigest.billing.repository.MovementSupportRepository;
import com.sanigest.billing.repository.ReconciledMovementRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Income and expense persistence. No remote calls: {@link MovementFacade} resolves identity and authorization before
 * opening the transaction. It reads {@link Movement} (collections, payments and manual ones) and only writes
 * {@link ManualMovement}: collections are recorded by {@link ReceivableService} or {@link CashSessionService}, and
 * payments arrive through {@link SupplierPaymentMovementService}.
 */
@Service
public class MovementService {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "El movimiento no existe en la empresa";
    static final String ALREADY_VOIDED = "El movimiento ya está anulado";
    static final String ONLY_MANUAL = "Solo se puede hacer en un movimiento manual";
    static final String RECONCILED = "reason: Está conciliado con el banco. Deshaz antes la conciliación";
    static final String NO_SUPPORT = "El movimiento no tiene soporte";
    /** The same limit as the other exports (the frontend's {@code CSV_MAX_ROWS}). */
    static final int MAX_EXPORT = 5000;
    /** From most recent to oldest; within a day, the last one recorded first. Stable order. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("date"), Sort.Order.desc("createdAt"),
        Sort.Order.desc("number"), Sort.Order.asc("id"));

    private final MovementRepository movements;
    private final ManualMovementRepository manual;
    private final MovementNumberSequence numbers;
    private final MovementSummaryQuery summaries;
    private final MoneyAccountService accounts;
    private final MovementSupportRepository supports;
    private final ReconciledMovementRepository reconciled;
    private final Clock clock;

    public MovementService(MovementRepository movements, ManualMovementRepository manual,
            MovementNumberSequence numbers, MovementSummaryQuery summaries, MoneyAccountService accounts,
            MovementSupportRepository supports, ReconciledMovementRepository reconciled, Clock clock) {
        this.movements = movements;
        this.manual = manual;
        this.numbers = numbers;
        this.summaries = summaries;
        this.accounts = accounts;
        this.supports = supports;
        this.reconciled = reconciled;
        this.clock = clock;
    }

    /** Page already converted within the transaction, plus the summary of the full filter and the period's balances. */
    @Transactional(readOnly = true)
    public <T> MovementPage<T> list(MovementQuery query, Function<Movement, T> mapper) {
        var page = movements.findAll(MovementSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), NEWEST_FIRST));
        return new MovementPage<>(PageResult.of(page, mapper), summaries.summary(query),
            accounts.balancesForTotals(query.companyId(), query.from(), query.to()));
    }

    @Transactional(readOnly = true)
    public CashFlow cashFlow(long companyId, LocalDate from, LocalDate to) {
        return new CashFlow(summaries.cashFlow(companyId, from, to), accounts.balancesForTotals(companyId, from, to));
    }

    @Transactional(readOnly = true)
    public Movement get(long companyId, UUID movementId) {
        return movements.findByCompanyIdAndId(companyId, movementId).orElseThrow(MovementService::notFound);
    }

    @Transactional(readOnly = true)
    public Optional<Movement> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return manual.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(m -> get(companyId, m.getId()));
    }

    /** Records a manual movement already validated by {@code MovementPolicy}; what is missing here is the date and that the accounts are valid. */
    @Transactional
    public Movement register(RegisterMovementCommand command, UUID actorId, String actorName, LocalDate today) {
        var existing = findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        if (command.date().isAfter(today)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "date: " + PaymentPolicy.DATE_IN_FUTURE);
        }
        accounts.requireActive(command.companyId(), command.accountId(), "account");
        if (command.destinationAccountId() != null) {
            accounts.requireActive(command.companyId(), command.destinationAccountId(), "destinationAccount");
        }
        var movement = ManualMovement.create(command, numbers.next(command.companyId()), actorId, actorName);
        try {
            manual.saveAndFlush(movement);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        return get(command.companyId(), movement.getId());
    }

    /** Voids a manual movement, locked: two simultaneous voidings do not overwrite each other, nor is it reconciled in the meantime. */
    @Transactional
    public Movement voidMovement(VoidMovementCommand command, UUID actorId, String actorName) {
        var movement = manualForUpdate(command.companyId(), command.movementId());
        if (reconciled.existsByMovementId(movement.getId())) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, RECONCILED);
        movement.voidIt(command.reason(), actorId, actorName, clock.instant());
        manual.saveAndFlush(movement);
        return get(command.companyId(), command.movementId());
    }

    /** Saves or replaces the supporting document. Locking the movement prevents two simultaneous first uploads. */
    @Transactional
    public Movement attach(AttachSupportCommand command, UUID actorId, String actorName) {
        var movement = manualForUpdate(command.companyId(), command.movementId());
        var support = supports.findById(movement.getId()).orElseGet(() -> MovementSupport.of(movement));
        support.replace(command.fileName(), command.contentType(), command.content(), actorId, actorName, clock.instant());
        supports.saveAndFlush(support);
        return get(command.companyId(), command.movementId());
    }

    @Transactional(readOnly = true)
    public MovementSupport support(long companyId, UUID movementId) {
        return supports.findByCompanyIdAndMovementId(companyId, movementId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NO_SUPPORT));
    }

    /** The whole filter, in the list's order, up to {@link #MAX_EXPORT} rows. */
    @Transactional(readOnly = true)
    public <T> T export(MovementQuery query, Function<List<Movement>, T> mapper) {
        var filter = MovementSpecifications.matching(query);
        long total = movements.count(filter);
        if (total > MAX_EXPORT) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, String.format(Locale.US,
                "Hay %,d movimientos y el máximo para exportar es %,d. Acota el período.", total, MAX_EXPORT));
        }
        return mapper.apply(movements.findAll(filter, NEWEST_FIRST));
    }

    /** Current and locked until the end of the transaction. */
    private ManualMovement manualForUpdate(long companyId, UUID movementId) {
        var movement = manual.findForUpdate(companyId, movementId).orElseThrow(() ->
            movements.findByCompanyIdAndId(companyId, movementId).isPresent()
                ? new ServiceException(ErrorCode.INVALID_ARGUMENT, ONLY_MANUAL) : notFound());
        if (movement.isVoided()) throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_VOIDED);
        return movement;
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
