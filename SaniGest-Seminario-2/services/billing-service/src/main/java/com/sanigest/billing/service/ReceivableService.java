package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.page.CustomerAgingPage;
import com.sanigest.billing.dtos.page.ReceivablePage;
import com.sanigest.billing.dtos.query.CustomerPaymentsQuery;
import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.result.PaymentResult;
import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.dtos.view.CustomerPayment;
import com.sanigest.billing.dtos.view.ReceivableDetail;
import com.sanigest.billing.dtos.view.Withholdable;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.ReceivableErrors;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.CustomerPaymentOutbox;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.repository.CollectionReminderRepository;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.repository.query.ReceivableTotalsQuery;
import com.sanigest.billing.repository.sequence.PaymentNumberSequence;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.facade.ReceivableFacade;
import com.sanigest.billing.utils.specification.ReceivableSpecifications;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of accounts receivable and collections. No remote calls: {@link ReceivableFacade} resolves identity and
 * authorization before opening the transaction. The collection, the receipt number and the invoice's new balance are
 * written together: if something fails, nothing is left halfway.
 */
@Service
public class ReceivableService {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final PaymentNumberSequence numbers;
    private final ReceivableTotalsQuery totals;
    private final MoneyAccountService accounts;
    private final CreditNoteRepository creditNotes;
    private final CollectionReminderRepository reminders;
    private final CashSessionService cash;
    private final CustomerPaymentOutbox paymentOutbox;
    private final DocumentAuditOutbox auditOutbox;

    public ReceivableService(InvoiceRepository invoices, PaymentRepository payments, PaymentNumberSequence numbers,
            ReceivableTotalsQuery totals, MoneyAccountService accounts, CreditNoteRepository creditNotes,
            CollectionReminderRepository reminders, CashSessionService cash, CustomerPaymentOutbox paymentOutbox,
            DocumentAuditOutbox auditOutbox) {
        this.invoices = invoices;
        this.payments = payments;
        this.numbers = numbers;
        this.totals = totals;
        this.accounts = accounts;
        this.creditNotes = creditNotes;
        this.reminders = reminders;
        this.cash = cash;
        this.paymentOutbox = paymentOutbox;
        this.auditOutbox = auditOutbox;
    }

    /** Page already converted within the transaction, plus the totals of the full filter. Stable order. */
    @Transactional(readOnly = true)
    public <T> ReceivablePage<T> list(ReceivableQuery query, Function<Invoice, T> mapper) {
        Sort sort = switch (query.sort()) {
            case DUE_DATE_ASC -> Sort.by(Sort.Order.asc("dueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"));
            case DUE_DATE_DESC -> Sort.by(Sort.Order.desc("dueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
            case BALANCE_DESC -> Sort.by(Sort.Order.desc("balance"), Sort.Order.asc("dueDate"), Sort.Order.asc("id"));
        };
        var page = invoices.findAll(ReceivableSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new ReceivablePage<>(PageResult.of(page, mapper), totals.calculateTotals(query));
    }

    /** Aging of balances per customer: the page and the total of all of them. */
    @Transactional(readOnly = true)
    public CustomerAgingPage byCustomer(ReceivableQuery query) {
        return new CustomerAgingPage(totals.byCustomer(query), totals.calculateBalances(query), query.today());
    }

    /** One balance per requested customer, in the same order; 0.00 if they owe nothing. A single query. */
    @Transactional(readOnly = true)
    public List<CustomerBalance> listCustomerBalances(long companyId, List<UUID> customerIds) {
        Map<UUID, BigDecimal> owed = invoices.outstandingByCustomer(companyId, customerIds).stream()
            .collect(Collectors.toMap(CustomerBalance::customerId, CustomerBalance::outstanding));
        return customerIds.stream().distinct()
            .map(id -> new CustomerBalance(id, InvoiceCalculator.roundToCents(owed.getOrDefault(id, BigDecimal.ZERO))))
            .toList();
    }

    /** A customer's collections, from most recent to oldest. */
    @Transactional(readOnly = true)
    public PageResult<CustomerPayment> listCustomerPayments(CustomerPaymentsQuery query) {
        return PageResult.of(payments.findByCustomer(query.companyId(), query.customerId(),
            PageRequest.of(query.page(), query.size())), Function.identity());
    }

    @Transactional(readOnly = true)
    public ReceivableDetail get(long companyId, UUID invoiceId, boolean withPayments, LocalDate today) {
        var invoice = requireReceivable(invoices.findByCompanyIdAndId(companyId, invoiceId));
        List<Payment> history = withPayments
            ? payments.findByCompanyIdAndInvoiceIdOrderByPaymentDateAscNumberAsc(companyId, invoiceId)
            : List.of();
        return new ReceivableDetail(invoice, history, today, calculateWithholdable(invoice),
            reminders.findLastSentOn(companyId, invoiceId).orElse(null));
    }

    @Transactional(readOnly = true)
    public Optional<PaymentResult> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return payments.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(payment -> new PaymentResult(payment,
                invoices.findByCompanyIdAndId(companyId, payment.getInvoiceId()).orElseThrow()));
    }

    /**
     * Records the collection with the invoice locked ({@code FOR UPDATE}): two simultaneous collections are serialized
     * and the second one sees the new balance and version. Order of the checks: the receivable exists; then the conflict
     * (paid or old version, 409), because with an already paid invoice the reason is not the amount; then balance and
     * dates (400).
     */
    @Transactional
    public PaymentResult register(RegisterPaymentCommand command, UUID actorId, String actorName, LocalDate today,
            String receiptPrefix) {
        var existing = payments.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return new PaymentResult(existing.get(),
                invoices.findByCompanyIdAndId(command.companyId(), existing.get().getInvoiceId()).orElseThrow());
        }
        // The shift is locked before the invoice: the same order as the register collection.
        var session = cash.openForCash(command.companyId(), actorId, command.method());
        var invoice = requireReceivable(invoices.findByCompanyIdAndIdForUpdate(command.companyId(),
            command.invoiceId()));
        if (invoice.getBalance().signum() == 0) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivableErrors.ALREADY_PAID);
        }
        if (invoice.getVersion() != command.invoiceVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivableErrors.VERSION_CONFLICT);
        }
        var errors = new ValidationErrors();
        if (command.amount().compareTo(invoice.getBalance()) > 0) {
            errors.reject("amount", PaymentPolicy.AMOUNT_OVER_BALANCE);
        }
        if (command.paymentDate().isBefore(invoice.getIssueDate())) {
            errors.reject("paymentDate", PaymentPolicy.DATE_BEFORE_ISSUE);
        } else if (command.paymentDate().isAfter(today)) {
            errors.reject("paymentDate", PaymentPolicy.DATE_IN_FUTURE);
        }
        if (command.withheld().signum() > 0) {
            var left = calculateWithholdable(invoice);
            if (command.isrWithheld().compareTo(left.isr()) > 0) {
                errors.reject("isrWithheld", PaymentPolicy.ISR_OVER_NET.formatted(left.isr().toPlainString()));
            }
            if (command.itbisWithheld().compareTo(left.itbis()) > 0) {
                errors.reject("itbisWithheld", PaymentPolicy.ITBIS_OVER_BILLED.formatted(left.itbis().toPlainString()));
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }

        if (!command.onlyWithheld()) accounts.requireActive(command.companyId(), command.accountId(), "account");

        var payment = Payment.create(invoice, numbers.next(command.companyId(), receiptPrefix), command, actorId, actorName);
        var before = AuditSnapshotMapper.ofBalance(invoice);
        invoice.applyPayment(payment);
        try {
            payments.saveAndFlush(payment);
            paymentOutbox.appendPayment(payment, invoice);
            auditOutbox.appendPaid(before, invoice, payment, actorId);
            session.ifPresent(cashSession -> cash.cashPayment(cashSession, invoice, payment,
                command.amount().subtract(command.withheld()),
                command.idempotencyKey()));
            return new PaymentResult(payment, invoices.saveAndFlush(invoice));
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
    }

    /** What was invoiced minus its credit notes and what the customer already withheld. */
    private Withholdable calculateWithholdable(Invoice invoice) {
        var notes = creditNotes.findByCompanyIdAndInvoiceIdOrderByNumberAsc(invoice.getCompanyId(), invoice.getId());
        BigDecimal itbis = notes.stream().map(CreditNote::getItbis).reduce(invoice.getItbis(), BigDecimal::subtract);
        BigDecimal net = notes.stream().map(CreditNote::getNet).reduce(invoice.getNet(), BigDecimal::subtract);
        return new Withholdable(net.subtract(invoice.getIsrWithheld()).max(InvoiceCalculator.ZERO),
            itbis.subtract(invoice.getItbisWithheld()).max(InvoiceCalculator.ZERO));
    }

    /** Only an invoice issued on credit is a receivable; any other answers as nonexistent. */
    private static Invoice requireReceivable(Optional<Invoice> invoice) {
        return invoice.filter(Invoice::isReceivable).orElseThrow(ReceivableErrors::notFound);
    }
}
