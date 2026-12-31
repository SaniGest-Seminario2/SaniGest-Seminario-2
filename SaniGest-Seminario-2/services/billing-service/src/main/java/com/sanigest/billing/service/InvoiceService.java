package com.sanigest.billing.service;

import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.dtos.AssignedNcf;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoicePage;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.UpdateInvoiceCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.InvoiceLine;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.messaging.InvoiceMailOutbox;
import com.sanigest.billing.messaging.InvoiceStockOutbox;
import com.sanigest.billing.messaging.SaleRecordedOutbox;
import com.sanigest.billing.enums.ElectronicStatus;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceSort;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceNumberSequence;
import com.sanigest.billing.repository.InvoiceQuota;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.InvoiceSpecifications;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoice persistence. It makes no remote calls: {@link InvoiceFacade} resolves identity, authorization, customer
 * and products before opening the transaction. The internal number and the NCF are assigned here, in the same
 * transaction as the write: if it is rolled back, they are not consumed.
 * <p>
 * The returned entities have their lines already loaded: they are converted outside the transaction.
 * <p>
 * Issuing an invoice (when creating it or from a draft) records in the outbox, in the same transaction, the stock
 * going out for its products ({@link InvoiceStockOutbox}), the sale for analytics ({@link SaleRecordedOutbox}) and,
 * if requested, the email to the customer ({@link InvoiceMailOutbox}).
 */
@Service
public class InvoiceService {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "La factura no existe en la empresa";
    static final String VERSION_CONFLICT = "La factura fue modificada por otro usuario; recárgala antes de guardar";
    static final String ALREADY_ISSUED = "La factura ya fue emitida y no se puede editar";

    static final String NOT_REJECTED = "Solo se reenvía una factura electrónica rechazada por la DGII";
    private static final BigDecimal BUYER_REQUIRED_FROM = new BigDecimal("250000");
    static final String BUYER_REQUIRED =
        "customerId: Una factura de RD$ 250,000 o más exige el RNC o la cédula del cliente";

    private final InvoiceRepository repository;
    private final InvoiceNumberSequence numbers;
    private final NcfSequence ncfs;
    private final InvoiceQuota quota;
    private final InvoiceStockOutbox stockOutbox;
    private final InvoiceMailOutbox mailOutbox;
    private final SaleRecordedOutbox saleOutbox;
    private final ElectronicInvoiceService electronicInvoices;
    private final ElectronicInvoiceRepository electronicRepository;
    private final Clock clock;
    private final MoneyAccountService accounts;
    private final CashSessionService cash;

    public InvoiceService(InvoiceRepository repository, InvoiceNumberSequence numbers, NcfSequence ncfs,
            InvoiceQuota quota, InvoiceStockOutbox stockOutbox, InvoiceMailOutbox mailOutbox, SaleRecordedOutbox saleOutbox,
            ElectronicInvoiceService electronicInvoices, ElectronicInvoiceRepository electronicRepository, Clock clock,
            MoneyAccountService accounts, CashSessionService cash) {
        this.repository = repository;
        this.numbers = numbers;
        this.ncfs = ncfs;
        this.quota = quota;
        this.stockOutbox = stockOutbox;
        this.mailOutbox = mailOutbox;
        this.saleOutbox = saleOutbox;
        this.electronicInvoices = electronicInvoices;
        this.electronicRepository = electronicRepository;
        this.clock = clock;
        this.accounts = accounts;
        this.cash = cash;
    }

    /** Without an email to the customer. Transactional too: the internal call does not go through the proxy. */
    @Transactional
    public Invoice create(CreateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId) {
        return create(command, customer, products, actorId, null);
    }

    /** Without an email to the customer. */
    @Transactional
    public Invoice update(UpdateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId) {
        return update(command, customer, products, actorId, null);
    }

    /**
     * Idempotent creation. The prior check of the key covers the usual retry; the partial unique index
     * {@code uk_invoices_company_idempotency_key} covers two simultaneous submissions
     * ({@link DuplicateIdempotencyKeyException}).
     */
    /** @param mailing email to the customer if the invoice is issued; {@code null} to not send it */
    @Transactional
    public Invoice create(CreateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId, InvoiceMailing mailing) {
        var existing = repository.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return loaded(existing.get());
        }
        var values = command.values();
        requireActiveAccount(values);
        useQuotaIfIssued(values, command.invoicesPerMonth());
        var session = sessionForCash(values, actorId);
        String number = numbers.next(values.companyId());
        var ncf = ncfIfIssued(values, command.electronicIssuer());
        var invoice = Invoice.create(command.invoiceId(), values, number, ncf.value(), customer, products,
            command.idempotencyKey(), actorId);
        invoice.ncfExpiresOn(ncf.expiresOn());
        setIssuerIfIssued(invoice, command.issuer());
        requireBuyerIfLarge(invoice);
        session.ifPresent(s -> cash.cashSale(s, invoice));
        Invoice saved;
        try {
            saved = repository.saveAndFlush(invoice);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        issued(saved, mailing, command.electronicIssuer(), command.allowNegativeStock());
        return loaded(saved);
    }

    /**
     * Draft with a quote's lines and prices, in the transaction that converts it. Cash: whoever invoices adjusts it
     * before issuing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(Quote quote, LocalDate today, UUID actorId) {
        var customer = new InvoiceCustomer(quote.getCustomerId(), quote.getCustomerName(), quote.getCustomerTaxId(), true);
        var invoice = draft(quote.getCompanyId(), customer, today, 0, quote.getNotes(), quote.getLines(),
            IncomeType.OPERATIONS, actorId);
        invoice.fromQuote(quote);
        return repository.saveAndFlush(invoice);
    }

    /** Draft for a recurring invoice's next date, in the transaction that moves it forward. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(RecurringInvoice recurring) {
        var customer = new InvoiceCustomer(recurring.getCustomerId(), recurring.getCustomerName(),
            recurring.getCustomerTaxId(), true);
        var invoice = draft(recurring.getCompanyId(), customer, recurring.getNextDate(), recurring.getCreditDays(),
            recurring.getNotes(), recurring.getLines(), recurring.getIncomeType(), recurring.getCreatedBy());
        invoice.fromRecurring(recurring);
        return repository.saveAndFlush(invoice);
    }

    /** Not saved. Receipt type according to the customer's document; {@code creditDays} 0 is cash. */
    private Invoice draft(long companyId, InvoiceCustomer customer, LocalDate issueDate, int creditDays, String notes,
            List<InvoiceLine> source, IncomeType incomeType, UUID actorId) {
        var items = new HashMap<UUID, CatalogItem>();
        source.forEach(l -> items.put(l.getProductId(),
            new CatalogItem(l.getProductName(), l.getProductType(), true, null, l.getUnitPrice(), l.getUnit())));
        var lines = source.stream().map(l -> new InvoiceLineCommand(l.getProductId(), l.getQuantity(),
            l.getUnitPrice(), l.getDiscountPercent(), l.getItbisRate(), l.isItbisExempt())).toList();
        var values = new InvoiceCommand(companyId, customer.id(),
            customer.taxId() == null ? InvoiceReceiptType.CONSUMIDOR_FINAL : InvoiceReceiptType.CREDITO_FISCAL,
            creditDays == 0 ? PaymentCondition.CASH : PaymentCondition.CREDIT, issueDate,
            creditDays == 0 ? null : issueDate.plusDays(creditDays), notes, InvoiceStatus.DRAFT, lines, null,
            incomeType, null, null);
        return Invoice.create(UUID.randomUUID(), values, numbers.next(companyId), null, customer, items, null, actorId);
    }

    @Transactional(readOnly = true)
    public Optional<Invoice> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(InvoiceService::loaded);
    }

    @Transactional(readOnly = true)
    public int issuedThisMonth(long companyId) {
        return quota.used(companyId);
    }

    @Transactional(readOnly = true)
    public Invoice get(long companyId, UUID invoiceId) {
        return loaded(repository.findByCompanyIdAndId(companyId, invoiceId).filter(i -> !i.isOpeningBalance())
            .orElseThrow(InvoiceService::notFound));
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. Only drafts are edited: an
     * issued invoice is immutable. Issuing the draft consumes the next NCF in the series.
     */
    @Transactional
    public Invoice update(UpdateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId, InvoiceMailing mailing) {
        var session = sessionForCash(command.values(), actorId);
        var invoice = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.invoiceId())
            .orElseThrow(InvoiceService::notFound);
        if (invoice.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw alreadyIssued();
        }
        var values = command.values();
        requireActiveAccount(values);
        useQuotaIfIssued(values, command.invoicesPerMonth());
        var ncf = ncfIfIssued(values, command.electronicIssuer());
        invoice.update(values, ncf.value(), customer, products);
        invoice.ncfExpiresOn(ncf.expiresOn());
        setIssuerIfIssued(invoice, command.issuer());
        requireBuyerIfLarge(invoice);
        session.ifPresent(s -> cash.cashSale(s, invoice));
        var saved = repository.saveAndFlush(invoice);
        issued(saved, mailing, command.electronicIssuer(), command.allowNegativeStock());
        return loaded(saved);
    }

    /**
     * Resends a rejected invoice to the DGII, with another e-NCF and the customer's current data. It does not count again
     * for the plan or move stock.
     */
    @Transactional
    public Invoice resend(long companyId, UUID invoiceId, InvoiceCustomer customer) {
        var invoice = repository.findByCompanyIdAndIdForUpdate(companyId, invoiceId).orElseThrow(InvoiceService::notFound);
        var electronic = electronicRepository.findForUpdate(invoiceId)
            .filter(e -> e.getStatus() == ElectronicStatus.REJECTED)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, NOT_REJECTED));
        String rejected = invoice.getNcf();
        var ncf = ncfs.next(companyId, invoice.getReceiptType(), true, invoice.getIssueDate());
        invoice.replaceRejectedNcf(ncf.value(), customer);
        invoice.ncfExpiresOn(ncf.expiresOn());
        requireBuyerIfLarge(invoice);
        electronic.resend(rejected, clock.instant());
        return loaded(repository.saveAndFlush(invoice));
    }

    /**
     * Page of the list, already converted with {@code mapper} within the transaction, plus the totals of the full filter ({@code null}
     * without {@code withTotals}). The order breaks ties by number and by {@code id} so that pagination is stable.
     */
    @Transactional(readOnly = true)
    public <T> InvoicePage<T> list(InvoiceQuery query, boolean withTotals, Function<Invoice, T> mapper) {
        Sort sort = query.sort() == InvoiceSort.ISSUE_DATE_ASC
            ? Sort.by(Sort.Order.asc("issueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
        var page = repository.findAll(InvoiceSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new InvoicePage<>(PageResult.of(page, mapper), withTotals ? repository.totals(query) : null);
    }

    private void issued(Invoice saved, InvoiceMailing mailing, String electronicIssuer, boolean allowNegativeStock) {
        if (saved.getStatus() != InvoiceStatus.ISSUED) {
            return;
        }
        stockOutbox.issued(saved, allowNegativeStock);
        saleOutbox.issued(saved);
        if (electronicIssuer != null) {
            // The email goes out when the DGII accepts it.
            electronicInvoices.issued(saved, electronicIssuer, mailing);
        } else if (mailing != null) {
            mailOutbox.issued(saved, mailing, null);
        }
    }

    static ServiceException alreadyIssued() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ISSUED);
    }

    /** In a draft too: the chosen account must exist in the company. */
    private void requireActiveAccount(InvoiceCommand values) {
        var accountId = values.cashPayment().accountId();
        if (accountId != null) accounts.requireActive(values.companyId(), accountId, "paymentAccount");
    }

    /** The issuer's open shift, if the sale is for cash and paid in cash. Without a shift, it only goes into the account. */
    private Optional<CashSession> sessionForCash(InvoiceCommand values, UUID actorId) {
        return values.status() == InvoiceStatus.ISSUED
            ? cash.openForCash(values.companyId(), actorId, values.cashPayment().method()) : Optional.empty();
    }

    private void useQuotaIfIssued(InvoiceCommand values, int invoicesPerMonth) {
        if (values.status() == InvoiceStatus.ISSUED) {
            quota.use(values.companyId(), invoicesPerMonth);
        }
    }

    /** No value in a draft. */
    private AssignedNcf ncfIfIssued(InvoiceCommand values, String electronicIssuer) {
        return values.status() == InvoiceStatus.ISSUED
            ? ncfs.next(values.companyId(), values.receiptType(), electronicIssuer != null, values.issueDate())
            : new AssignedNcf(null, null);
    }

    private static void setIssuerIfIssued(Invoice invoice, InvoiceIssuer issuer) {
        if (issuer != null && invoice.getStatus() == InvoiceStatus.ISSUED) invoice.issuedBy(issuer);
    }

    /** DGII rule: from this amount on, the consumer invoice identifies the buyer, in the e-CF or in the 607. */
    private static void requireBuyerIfLarge(Invoice invoice) {
        if (invoice.getStatus() == InvoiceStatus.ISSUED && invoice.getCustomerTaxId() == null
                && invoice.getTotal().compareTo(BUYER_REQUIRED_FROM) >= 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, BUYER_REQUIRED);
        }
    }

    /** The lines are lazy: they are loaded before leaving the transaction ({@code open-in-view} is off). */
    private static Invoice loaded(Invoice invoice) {
        invoice.getLines().size();
        return invoice;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
