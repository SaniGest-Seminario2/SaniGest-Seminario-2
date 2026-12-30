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
 * Cash register persistence. No remote calls: {@link CashSessionFacade} resolves identity and authorization before
 * opening the transaction. A register collection writes together the invoice payments ({@code invoice_payments}, one per
 * method with an applied amount), the invoice's new balance, the register collection and the shift's totals: if
 * something fails, nothing is left halfway.
 */
@Service
public class CashSessionService {

    /** Same message if it does not exist, or if it belongs to another company or to another cashier (without permission to see it). */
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

    /** {@code cashierId} {@code null} = can see everyone's; otherwise, only theirs. */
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
     * The cashier's open shift, locked, for a cash sale or refund; empty if they have none. It is requested before
     * locking the invoice: the same order as {@link #collect}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<CashSession> openForCash(long companyId, UUID cashierId, PaymentMethod method) {
        return method == PaymentMethod.CASH ? sessions.findOpenForUpdate(companyId, cashierId) : Optional.empty();
    }

    /**
     * Adds a cash sale paid in cash to the shift. One dated before the opening records a past sale: its money is not in
     * the register being counted.
     */
    void cashSale(CashSession session, Invoice invoice) {
        if (invoice.getIssueDate().isBefore(session.getOpenedAt().atZone(ZONE).toLocalDate())) return;
        session.registerCashSale(invoice.getTotal());
        invoice.receivedIn(session);
    }

    /**
     * Adds to the shift a cash collection made from Cuentas por cobrar: that money is also in the drawer. It is kept as a
     * register collection with a single method, for what came in (without what the customer withheld). One dated before
     * the opening records a past collection and does not count, as in {@link #cashSale}.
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

    /** By descending opening; stable order. */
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
     * Opens the cashier's shift. A second open shift is prevented by the partial index
     * {@code uk_cash_sessions_one_open} even if two openings compete: the losing one gets ALREADY_EXISTS (or, with the
     * same key, the winning shift in {@link CashSessionFacade}).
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

    /** Extends one's own shift, locked. Once expired it is no longer extended: the count comes first. */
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
     * Closes the shift with the count, locked ({@code FOR UPDATE}). With {@code anyCashier} also another cashier's, but
     * only if it expired or has no expiry: a current one may be collecting. Order: the shift exists and they can close it;
     * then the conflict (closed, another cashier's current one or an old version, 409); then the required notes if the
     * difference is not zero (400).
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
     * Register collection with the shift and the invoice locked ({@code FOR UPDATE}, always in that order). Order of the
     * checks: the shift belongs to the cashier and the invoice is a receivable; then the conflicts (shift closed, expired or
     * changed, invoice paid or changed: 409), because with an already paid invoice the reason is not the amount; then the excess
     * against the cash (400). It creates one invoice payment per method with an applied amount.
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

    /** Key of each method's invoice payment: stable for the same register collection key. */
    static UUID paymentKey(UUID collectionKey, int index) {
        return UUID.nameUUIDFromBytes(("cash:" + collectionKey + ":" + index).getBytes(StandardCharsets.UTF_8));
    }

    /** Key of the register collection that goes with a collection from Cuentas por cobrar: it does not clash with those of register collections. */
    private static UUID receivableKey(UUID paymentKey) {
        return UUID.nameUUIDFromBytes(("receivable:" + paymentKey).getBytes(StandardCharsets.UTF_8));
    }

    /** The shift, locked, only if it belongs to the actor; another cashier cannot operate it (it answers as nonexistent). */
    private CashSession own(long companyId, UUID sessionId, UUID actorId) {
        return sessions.findByCompanyIdAndIdForUpdate(companyId, sessionId)
            .filter(s -> s.getCashierId().equals(actorId))
            .orElseThrow(CashSessionService::notFound);
    }

    static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
