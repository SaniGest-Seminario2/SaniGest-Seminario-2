package com.sanigest.billing.service;

import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.entity.ManualMovement;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.repository.ManualMovementRepository;
import com.sanigest.billing.repository.MovementNumberSequence;
import com.sanigest.billing.repository.MovementRepository;
import com.sanigest.billing.repository.MovementSpecifications;
import com.sanigest.billing.repository.MovementSummaryQuery;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de ingresos y egresos. Sin llamadas remotas: identidad y autorización las resuelve
 * {@link MovementFacade} antes de abrir la transacción. Lee {@link Movement} (cobros, pagos y manuales) y solo escribe
 * {@link ManualMovement}: los cobros los registra {@link ReceivableService} o {@link CashSessionService}, y los pagos
 * llegan por {@link SupplierPaymentMovementService}.
 */
@Service
public class MovementService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "El movimiento no existe en la empresa";
    /** Del más reciente al más antiguo; en un mismo día, el último registrado primero. Orden estable. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("date"), Sort.Order.desc("createdAt"),
        Sort.Order.desc("number"), Sort.Order.asc("id"));

    private final MovementRepository movements;
    private final ManualMovementRepository manual;
    private final MovementNumberSequence numbers;
    private final MovementSummaryQuery summaries;
    private final MoneyAccountService accounts;

    public MovementService(MovementRepository movements, ManualMovementRepository manual,
            MovementNumberSequence numbers, MovementSummaryQuery summaries, MoneyAccountService accounts) {
        this.movements = movements;
        this.manual = manual;
        this.numbers = numbers;
        this.summaries = summaries;
        this.accounts = accounts;
    }

    /** Página ya convertida dentro de la transacción, más el resumen del filtro completo y los saldos del período. */
    @Transactional(readOnly = true)
    public <T> MovementPage<T> list(MovementQuery query, Function<Movement, T> mapper) {
        var page = movements.findAll(MovementSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), NEWEST_FIRST));
        return new MovementPage<>(PageResult.of(page, mapper), summaries.summary(query),
            accounts.balancesForTotals(query.companyId(), query.from(), query.to()));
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

    /** Registra un movimiento manual ya validado por {@code MovementPolicy}; aquí falta la fecha y que las cuentas valgan. */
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

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
