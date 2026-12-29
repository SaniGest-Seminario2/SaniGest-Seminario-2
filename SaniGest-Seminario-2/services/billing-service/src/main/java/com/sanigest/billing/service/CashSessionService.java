package com.sanigest.billing.service;

import org.springframework.transaction.annotation.Propagation;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CashSessionDetail;
import com.sanigest.billing.dtos.CashSessionQuery;
import com.sanigest.billing.dtos.CloseSessionCommand;
import com.sanigest.billing.dtos.CollectionResult;
import com.sanigest.billing.dtos.ExtendSessionCommand;
import com.sanigest.billing.dtos.OpenSessionCommand;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RegisterCollectionCommand;
import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.CashSessionStatus;
import com.sanigest.billing.policy.CashPolicy;
import com.sanigest.billing.repository.CashCollectionRepository;
import com.sanigest.billing.repository.CashNumberSequence;
import com.sanigest.billing.repository.CashSessionRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentNumberSequence;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.criteria.Predicate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de caja. Sin llamadas remotas: identidad y autorización las resuelve {@link CashSessionFacade} antes de
 * abrir la transacción. Un cobro en caja escribe juntos los cobros de factura ({@code invoice_payments}, uno por medio
 * con importe aplicado), el nuevo saldo de la factura, el cobro en caja y los totales del turno: si algo falla, no queda
 * nada a medias.
 */
@Service
public class CashSessionService {

    /** Mismo mensaje si no existe, si es de otra empresa o de otro cajero (sin permiso para verlo). */
    public static final String NOT_FOUND = "El turno de caja no existe en la empresa";
    static final String NO_OPEN_SESSION = "No tienes un turno de caja abierto";
    static final String ALREADY_OPEN = "Ya tienes un turno de caja abierto";
    static final String SESSION_CLOSED = "El turno de caja está cerrado";
    static final String SESSION_EXPIRED = "El turno de caja venció: haz el arqueo para cerrarlo";
    static final String NOT_EXTENDABLE = "Este turno no tiene vencimiento";
    static final String STILL_IN_USE = "El turno sigue vigente: solo lo cierra su cajero";
    static final String SESSION_CHANGED = "El turno cambió; revisa los datos antes de continuar";
    private static final ZoneId ZONE = ZoneId.of(BusinessCalendar.ZONE);

    private final CashSessionRepository sessions;
    private final CashCollectionRepository collections;
    private final CashNumberSequence numbers;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final PaymentNumberSequence paymentNumbers;
    private final CreditNoteRepository creditNotes;
    private final MoneyAccountService accounts;
    private final Clock clock;

    public CashSessionService(CashSessionRepository sessions, CashCollectionRepository collections,
            CashNumberSequence numbers, InvoiceRepository invoices, PaymentRepository payments,
            PaymentNumberSequence paymentNumbers, CreditNoteRepository creditNotes, MoneyAccountService accounts,
            Clock clock) {
        this.sessions = sessions;
        this.collections = collections;
        this.numbers = numbers;
        this.invoices = invoices;
        this.payments = payments;
        this.paymentNumbers = paymentNumbers;
        this.creditNotes = creditNotes;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CashSession current(long companyId, UUID cashierId) {
        return sessions.findByCompanyIdAndCashierIdAndStatus(companyId, cashierId, CashSessionStatus.OPEN)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NO_OPEN_SESSION));
    }

    /** {@code cashierId} {@code null} = puede ver los de todos; si no, solo los suyos. */
    @Transactional(readOnly = true)
    public CashSessionDetail get(long companyId, UUID sessionId, UUID onlyCashier) {
        var session = sessions.findByCompanyIdAndId(companyId, sessionId)
            .filter(s -> onlyCashier == null || s.getCashierId().equals(onlyCashier))
            .orElseThrow(CashSessionService::notFound);
        return new CashSessionDetail(session,
            collections.findByCompanyIdAndSessionIdOrderByCreatedAtDescNumberDesc(companyId, sessionId),
            invoices.findByCompanyIdAndCashSessionIdOrderByNumberDesc(companyId, sessionId),
            creditNotes.findByCompanyIdAndCashSessionIdOrderByNumberDesc(companyId, sessionId));
    }

    /**
     * El turno abierto del cajero, bloqueado, para una venta o devolución en efectivo; vacío si no tiene. Se pide antes
     * de bloquear la factura: el mismo orden que {@link #collect}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<CashSession> openForCash(long companyId, UUID cashierId, PaymentMethod method) {
        return method == PaymentMethod.CASH ? sessions.findOpenForUpdate(companyId, cashierId) : Optional.empty();
    }

    /**
     * Suma al turno una venta de contado en efectivo. Una con fecha anterior a la apertura registra una venta pasada: su
     * dinero no está en la caja que se cuenta.
     */
    void cashSale(CashSession session, Invoice invoice) {
        if (invoice.getIssueDate().isBefore(session.getOpenedAt().atZone(ZONE).toLocalDate())) return;
        session.registerCashSale(invoice.getTotal());
        invoice.receivedIn(session);
    }

    /**
     * Suma al turno un cobro en efectivo hecho desde Cuentas por cobrar: ese dinero también está en la gaveta. Queda como
     * un cobro en caja de un solo medio, por lo que entró (sin lo que retuvo el cliente). Uno con fecha anterior a la
     * apertura registra un cobro pasado y no cuenta, como en {@link #cashSale}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cashPayment(CashSession session, Invoice invoice, Payment payment, BigDecimal received, UUID key) {
        if (payment.getPaymentDate().isBefore(session.getOpenedAt().atZone(ZONE).toLocalDate())) return;
        var tender = new CashCollection.Tender(PaymentMethod.CASH, received, payment.getReference(), payment.getId());
        collections.save(CashCollection.create(session, invoice, numbers.nextCollection(invoice.getCompanyId()), received,
            received, BigDecimal.ZERO.setScale(2), List.of(tender), payment.getNotes(), receivableKey(key),
            session.getCashierId()));
        session.registerCollection(received, received, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** Por apertura descendente; orden estable. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(CashSessionQuery query, Function<CashSession, T> mapper) {
        Specification<CashSession> spec = (root, q, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) predicates.add(cb.equal(root.get("status"), query.status()));
            if (query.cashierId() != null) predicates.add(cb.equal(root.get("cashierId"), query.cashierId()));
            if (query.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("openedAt"), query.from().atStartOfDay(ZONE).toInstant()));
            }
            if (query.to() != null) {
                predicates.add(cb.lessThan(root.get("openedAt"), query.to().plusDays(1).atStartOfDay(ZONE).toInstant()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        var page = sessions.findAll(spec, PageRequest.of(query.page(), query.size(),
            Sort.by(Sort.Order.desc("openedAt"), Sort.Order.desc("number"), Sort.Order.asc("id"))));
        return PageResult.of(page, mapper);
    }

    @Transactional(readOnly = true)
    public Optional<CashSession> findOpenedWith(long companyId, UUID key) {
        return sessions.findByCompanyIdAndOpenIdempotencyKey(companyId, key);
    }

    @Transactional(readOnly = true)
    public Optional<CashSession> findClosedWith(long companyId, UUID key) {
        return sessions.findByCompanyIdAndCloseIdempotencyKey(companyId, key);
    }

    @Transactional(readOnly = true)
    public Optional<CollectionResult> findCollectionWith(long companyId, UUID key) {
        return collections.findByCompanyIdAndIdempotencyKey(companyId, key).map(c -> new CollectionResult(c,
            invoices.findByCompanyIdAndId(companyId, c.getInvoiceId()).orElseThrow(),
            sessions.findByCompanyIdAndId(companyId, c.getSessionId()).orElseThrow()));
    }

    /**
     * Abre el turno del cajero. Un segundo turno abierto lo impide el índice parcial {@code uk_cash_sessions_one_open}
     * aunque dos aperturas compitan: la perdedora recibe ALREADY_EXISTS (o, con la misma clave, el turno ganador en
     * {@link CashSessionFacade}).
     */
    @Transactional
    public CashSession open(OpenSessionCommand command, UUID cashierId, String cashierName) {
        var existing = sessions.findByCompanyIdAndOpenIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        if (sessions.findByCompanyIdAndCashierIdAndStatus(command.companyId(), cashierId, CashSessionStatus.OPEN).isPresent()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_OPEN);
        }
        var session = CashSession.open(command.companyId(), numbers.nextSession(command.companyId()), cashierId,
            cashierName, command.openingFloat(), Duration.ofHours(command.durationHours()), command.idempotencyKey(),
            clock.instant());
        try {
            return sessions.saveAndFlush(session);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
    }

    /** Alarga el turno propio, bloqueado. Vencido ya no se extiende: primero el arqueo. */
    @Transactional
    public CashSession extend(ExtendSessionCommand command, UUID actorId) {
        var session = own(command.companyId(), command.sessionId(), actorId);
        var now = clock.instant();
        if (!session.isOpen()) throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_CLOSED);
        if (session.isExpired(now)) throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_EXPIRED);
        if (session.getExpiresAt() == null) throw new ServiceException(ErrorCode.ALREADY_EXISTS, NOT_EXTENDABLE);
        if (session.getVersion() != command.version()) throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_CHANGED);
        var extra = Duration.ofHours(command.hours());
        if (session.getExpiresAt().plus(extra).isAfter(now.plus(Duration.ofHours(CashPolicy.MAX_HOURS)))) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "hours: " + CashPolicy.EXTENSION_TOO_LONG);
        }
        session.extend(extra);
        return sessions.saveAndFlush(session);
    }

    /**
     * Cierra el turno con el arqueo, bloqueado ({@code FOR UPDATE}). Con {@code anyCashier} también el de otro cajero, pero
     * solo si venció o no tiene vencimiento: uno vigente puede estar cobrando. Orden: el turno existe y puede cerrarlo;
     * luego el conflicto (cerrado, vigente de otro o versión vieja, 409); después las notas obligatorias si la diferencia
     * no es cero (400).
     */
    @Transactional
    public CashSession close(CloseSessionCommand command, UUID actorId, String actorName, boolean anyCashier) {
        var existing = sessions.findByCompanyIdAndCloseIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var session = sessions.findByCompanyIdAndIdForUpdate(command.companyId(), command.sessionId())
            .filter(s -> anyCashier || s.getCashierId().equals(actorId)).orElseThrow(CashSessionService::notFound);
        if (session.isOpen() && !session.getCashierId().equals(actorId) && session.getExpiresAt() != null
                && !session.isExpired(clock.instant())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, STILL_IN_USE);
        }
        if (!session.isOpen() || session.getVersion() != command.version()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, session.isOpen() ? SESSION_CHANGED : SESSION_CLOSED);
        }
        boolean even = command.countedCash().compareTo(session.expectedCash()) == 0;
        if (!even && command.notes() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "notes: " + CashPolicy.NOTES_REQUIRED);
        }
        session.close(command.countedCash(), command.notes(), actorId, actorName, command.idempotencyKey());
        try {
            return sessions.saveAndFlush(session);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
    }

    /**
     * Cobro en caja con el turno y la factura bloqueados ({@code FOR UPDATE}, siempre en ese orden). Orden de las
     * comprobaciones: el turno es del cajero y la factura es una cuenta por cobrar; luego los conflictos (turno cerrado,
     * vencido o cambiado, factura pagada o cambiada: 409), porque con una factura ya pagada el motivo no es el monto; después el
     * excedente frente al efectivo (400). Crea un cobro de factura por medio con importe aplicado.
     */
    @Transactional
    public CollectionResult collect(RegisterCollectionCommand command, UUID actorId, String actorName, LocalDate today,
            String receiptPrefix) {
        var existing = findCollectionWith(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var session = own(command.companyId(), command.sessionId(), actorId);
        var invoice = invoices.findByCompanyIdAndIdForUpdate(command.companyId(), command.invoiceId())
            .filter(Invoice::isReceivable).orElseThrow(ReceivableService::notFound);
        if (!session.isOpen()) throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_CLOSED);
        if (session.isExpired(clock.instant())) throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_EXPIRED);
        if (session.getVersion() != command.sessionVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SESSION_CHANGED);
        }
        if (invoice.getBalance().signum() == 0) throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivableService.ALREADY_PAID);
        if (invoice.getVersion() != command.invoiceVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivableService.VERSION_CONFLICT);
        }
        var split = CashPolicy.split(invoice.getBalance(), command.tenders());
        if (split.excessOverCash()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "tenders: " + CashPolicy.EXCESS_OVER_CASH);
        }

        var tenders = new ArrayList<CashCollection.Tender>();
        for (int i = 0; i < command.tenders().size(); i++) {
            var t = command.tenders().get(i);
            var applied = split.appliedByTender().get(i);
            accounts.requireActive(command.companyId(), t.accountId(), "tenders[" + i + "].account");
            UUID paymentId = null;
            if (applied.signum() > 0) {
                var payment = Payment.create(invoice, paymentNumbers.next(command.companyId(), receiptPrefix), applied, today,
                    t.method(), t.accountId(), t.reference(), command.notes(),
                    paymentKey(command.idempotencyKey(), i), actorId, actorName);
                invoice.applyPayment(applied);
                payments.save(payment);
                paymentId = payment.getId();
            }
            tenders.add(new CashCollection.Tender(t.method(), t.amount(), t.reference(), paymentId));
        }
        var collection = CashCollection.create(session, invoice, numbers.nextCollection(command.companyId()),
            split.received(), split.applied(), split.change(), tenders, command.notes(), command.idempotencyKey(),
            actorId);
        session.registerCollection(split.applied(), split.cash(), split.change(), split.others());
        try {
            payments.flush();
            collections.saveAndFlush(collection);
            return new CollectionResult(collection, invoices.saveAndFlush(invoice), sessions.saveAndFlush(session));
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
    }

    /** Clave del cobro de factura de cada medio: estable para la misma clave del cobro en caja. */
    static UUID paymentKey(UUID collectionKey, int index) {
        return UUID.nameUUIDFromBytes(("cash:" + collectionKey + ":" + index).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave del cobro en caja que acompaña a un cobro de Cuentas por cobrar: no choca con las del cobro en caja. */
    private static UUID receivableKey(UUID paymentKey) {
        return UUID.nameUUIDFromBytes(("receivable:" + paymentKey).getBytes(StandardCharsets.UTF_8));
    }

    /** El turno, bloqueado, solo si es del actor; otro cajero no puede operarlo (responde como inexistente). */
    private CashSession own(long companyId, UUID sessionId, UUID actorId) {
        return sessions.findByCompanyIdAndIdForUpdate(companyId, sessionId)
            .filter(s -> s.getCashierId().equals(actorId))
            .orElseThrow(CashSessionService::notFound);
    }

    static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
