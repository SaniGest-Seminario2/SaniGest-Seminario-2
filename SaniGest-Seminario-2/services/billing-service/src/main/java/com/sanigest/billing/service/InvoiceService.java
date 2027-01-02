package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.page.InvoicePage;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.view.AssignedNcf;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.sort.InvoiceSort;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.InvoiceErrors;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.messaging.outbox.InvoiceMailOutbox;
import com.sanigest.billing.messaging.outbox.InvoiceStockOutbox;
import com.sanigest.billing.messaging.outbox.SaleRecordedOutbox;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceQuotaRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.InvoiceNumberSequence;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.utils.facade.InvoiceFacade;
import com.sanigest.billing.utils.specification.InvoiceSpecifications;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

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
 * if requested, the email to the customer ({@link InvoiceMailOutbox}). Every change is also recorded for the audit log
 * ({@link DocumentAuditOutbox}).
 */
@Service
public class InvoiceService {

    private static final BigDecimal BUYER_REQUIRED_FROM = new BigDecimal("250000");

    private final InvoiceRepository repository;
    private final InvoiceNumberSequence numbers;
    private final NcfSequence ncfs;
    private final InvoiceQuotaRepository quota;
    private final InvoiceStockOutbox stockOutbox;
    private final InvoiceMailOutbox mailOutbox;
    private final SaleRecordedOutbox saleOutbox;
    private final DocumentAuditOutbox auditOutbox;
    private final ElectronicInvoiceService electronicInvoices;
    private final ElectronicInvoiceRepository electronicRepository;
    private final Clock clock;
    private final MoneyAccountService accounts;
    private final CashSessionService cash;

    public InvoiceService(InvoiceRepository repository, InvoiceNumberSequence numbers, NcfSequence ncfs,
            InvoiceQuotaRepository quota, InvoiceStockOutbox stockOutbox, InvoiceMailOutbox mailOutbox,
            SaleRecordedOutbox saleOutbox, DocumentAuditOutbox auditOutbox,
            ElectronicInvoiceService electronicInvoices, ElectronicInvoiceRepository electronicRepository, Clock clock,
            MoneyAccountService accounts, CashSessionService cash) {
        this.repository = repository;
        this.numbers = numbers;
        this.ncfs = ncfs;
        this.quota = quota;
        this.stockOutbox = stockOutbox;
        this.mailOutbox = mailOutbox;
        this.saleOutbox = saleOutbox;
        this.auditOutbox = auditOutbox;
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
            return withLinesLoaded(existing.get());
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
        session.ifPresent(cashSession -> cash.cashSale(cashSession, invoice));
        Invoice saved;
        try {
            saved = repository.saveAndFlush(invoice);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        auditOutbox.appendCreated(saved, actorId);
        publishIssued(saved, mailing, command.electronicIssuer(), command.allowNegativeStock());
        return withLinesLoaded(saved);
    }

    /**
     * Draft with a quote's lines and prices, in the transaction that converts it. Cash: whoever invoices adjusts it
     * before issuing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(Quote quote, LocalDate today, UUID actorId) {
        var customer = new InvoiceCustomer(quote.getCustomerId(), quote.getCustomerName(), quote.getCustomerTaxId(), true);
        var invoice = createDraft(quote.getCompanyId(), customer, today, 0, quote.getNotes(), quote.getLines(),
            IncomeType.OPERATIONS, actorId);
        invoice.fromQuote(quote);
        var saved = repository.saveAndFlush(invoice);
        auditOutbox.appendCreated(saved, actorId);
        return saved;
    }

    /** Draft for a recurring invoice's next date, in the transaction that moves it forward. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(RecurringInvoice recurring) {
        var customer = new InvoiceCustomer(recurring.getCustomerId(), recurring.getCustomerName(),
            recurring.getCustomerTaxId(), true);
        var invoice = createDraft(recurring.getCompanyId(), customer, recurring.getNextDate(),
            recurring.getCreditDays(),
            recurring.getNotes(), recurring.getLines(), recurring.getIncomeType(), recurring.getCreatedBy());
        invoice.fromRecurring(recurring);
        var saved = repository.saveAndFlush(invoice);
        // The system creates it, not whoever scheduled the recurring invoice.
        auditOutbox.appendCreated(saved, null);
        return saved;
    }

    /** Not saved. Receipt type according to the customer's document; {@code creditDays} 0 is cash. */
    private Invoice createDraft(long companyId, InvoiceCustomer customer, LocalDate issueDate, int creditDays,
        String notes,
            List<InvoiceLine> source, IncomeType incomeType, UUID actorId) {
        var items = new HashMap<UUID, CatalogItem>();
        source.forEach(invoiceLine -> items.put(invoiceLine.getProductId(),
            new CatalogItem(invoiceLine.getProductName(), invoiceLine.getProductType(), true, null,
                invoiceLine.getUnitPrice(), invoiceLine.getUnit(), false, false, invoiceLine.getCategoryId(),
                invoiceLine.getParentId(), invoiceLine.getParentName(), false)));
        var lines = source.stream().map(InvoiceService::copyOf).toList();
        var values = new InvoiceCommand(companyId, customer.id(),
            customer.taxId() == null ? InvoiceReceiptType.CONSUMIDOR_FINAL : InvoiceReceiptType.CREDITO_FISCAL,
            creditDays == 0 ? PaymentCondition.CASH : PaymentCondition.CREDIT, issueDate,
            creditDays == 0 ? null : issueDate.plusDays(creditDays), notes, InvoiceStatus.DRAFT, lines, null,
            incomeType, null, null);
        return Invoice.create(UUID.randomUUID(), values, numbers.next(companyId), null, customer, items, null, actorId);
    }

    /** With the same price, and where it came from, and the same unit, even if the catalog's holds another quantity now. */
    private static InvoiceLineCommand copyOf(InvoiceLine line) {
        var copy = new InvoiceLineCommand(line.getProductId(), line.getQuantity(), line.getUnitPrice(), line.getDiscountPercent(),
            line.getItbisRate(), line.isItbisExempt()).withUnit(line.getUnit(), line.getUnitFactor());
        return line.getOriginalPrice() != null ? copy.withManualPrice(line.getOriginalPrice())
            : copy.withPrice(new SalePrice(line.getUnitPrice(), line.getPriceListId(), line.getPriceListName()));
    }

    @Transactional(readOnly = true)
    public Optional<Invoice> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(InvoiceService::withLinesLoaded);
    }

    @Transactional(readOnly = true)
    public int issuedThisMonth(long companyId) {
        return quota.countIssued(companyId);
    }

    @Transactional(readOnly = true)
    public Invoice get(long companyId, UUID invoiceId) {
        return withLinesLoaded(repository.findByCompanyIdAndId(companyId, invoiceId)
            .filter(invoice -> !invoice.isOpeningBalance())
            .orElseThrow(InvoiceErrors::notFound));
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
            .orElseThrow(InvoiceErrors::notFound);
        if (invoice.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvoiceErrors.VERSION_CONFLICT);
        }
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw InvoiceErrors.alreadyIssued();
        }
        var values = command.values();
        requireActiveAccount(values);
        useQuotaIfIssued(values, command.invoicesPerMonth());
        var ncf = ncfIfIssued(values, command.electronicIssuer());
        var before = AuditSnapshotMapper.of(invoice);
        invoice.update(values, ncf.value(), customer, products);
        invoice.ncfExpiresOn(ncf.expiresOn());
        setIssuerIfIssued(invoice, command.issuer());
        requireBuyerIfLarge(invoice);
        session.ifPresent(cashSession -> cash.cashSale(cashSession, invoice));
        var saved = repository.saveAndFlush(invoice);
        auditOutbox.appendUpdated(before, saved, actorId);
        publishIssued(saved, mailing, command.electronicIssuer(), command.allowNegativeStock());
        return withLinesLoaded(saved);
    }

    /**
     * Resends a rejected invoice to the DGII, with another e-NCF and the customer's current data. It does not count again
     * for the plan or move stock.
     */
    @Transactional
    public Invoice resend(long companyId, UUID invoiceId, InvoiceCustomer customer, UUID actorId) {
        var invoice = repository.findByCompanyIdAndIdForUpdate(companyId, invoiceId).orElseThrow(InvoiceErrors::notFound);
        var electronic = electronicRepository.findForUpdate(invoiceId)
            .filter(electronicInvoice -> electronicInvoice.getStatus() == ElectronicStatus.REJECTED)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, InvoiceErrors.NOT_REJECTED));
        var before = AuditSnapshotMapper.of(invoice);
        String rejected = invoice.getNcf();
        var ncf = ncfs.next(companyId, invoice.getReceiptType(), true, invoice.getIssueDate());
        invoice.replaceRejectedNcf(ncf.value(), customer);
        invoice.ncfExpiresOn(ncf.expiresOn());
        requireBuyerIfLarge(invoice);
        electronic.resend(rejected, clock.instant());
        var saved = repository.saveAndFlush(invoice);
        auditOutbox.appendUpdated(before, saved, actorId);
        return withLinesLoaded(saved);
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
        return new InvoicePage<>(PageResult.of(page, mapper), withTotals ? repository.calculateTotals(query) : null);
    }

    private void publishIssued(Invoice saved, InvoiceMailing mailing, String electronicIssuer,
        boolean allowNegativeStock) {
        if (saved.getStatus() != InvoiceStatus.ISSUED) {
            return;
        }
        stockOutbox.appendIssued(saved, allowNegativeStock);
        saleOutbox.appendIssued(saved);
        if (electronicIssuer != null) {
            // The email goes out when the DGII accepts it.
            electronicInvoices.registerIssued(saved, electronicIssuer, mailing);
        } else if (mailing != null) {
            mailOutbox.appendIssued(saved, mailing, null);
        }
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
            quota.consumeOne(values.companyId(), invoicesPerMonth);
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
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, InvoiceErrors.BUYER_REQUIRED);
        }
    }

    /** The lines are lazy: they are loaded before leaving the transaction ({@code open-in-view} is off). */
    private static Invoice withLinesLoaded(Invoice invoice) {
        invoice.getLines().size();
        return invoice;
    }
}
