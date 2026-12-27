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
 * Persistencia de facturas. No hace llamadas remotas: la identidad, la autorización, el cliente y los productos los
 * resuelve {@link InvoiceFacade} antes de abrir la transacción. El número interno y el NCF se asignan aquí, en la
 * misma transacción que la escritura: si se revierte, no se consumen.
 * <p>
 * Las entidades devueltas llevan las líneas ya cargadas: se convierten fuera de la transacción.
 * <p>
 * Emitir una factura (al crearla o desde un borrador) registra en el outbox, en la misma transacción, la salida de
 * existencias de sus productos ({@link InvoiceStockOutbox}), la venta para analítica ({@link SaleRecordedOutbox}) y,
 * si se pidió, el correo al cliente ({@link InvoiceMailOutbox}).
 */
@Service
public class InvoiceService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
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

    /** Sin correo al cliente. Transaccional también: la llamada interna no pasa por el proxy. */
    @Transactional
    public Invoice create(CreateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId) {
        return create(command, customer, products, actorId, null);
    }

    /** Sin correo al cliente. */
    @Transactional
    public Invoice update(UpdateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId) {
        return update(command, customer, products, actorId, null);
    }

    /**
     * Alta idempotente. La comprobación previa de la clave cubre el reintento habitual; el índice único parcial
     * {@code uk_invoices_company_idempotency_key} cubre dos envíos simultáneos ({@link DuplicateIdempotencyKeyException}).
     */
    /** @param mailing correo al cliente si la factura se emite; {@code null} para no enviarlo */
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
        issued(saved, mailing, command.electronicIssuer());
        return loaded(saved);
    }

    /**
     * Borrador con las líneas y precios de una cotización, en la transacción que la convierte. De contado: quien factura
     * lo ajusta antes de emitir.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(Quote quote, LocalDate today, UUID actorId) {
        var customer = new InvoiceCustomer(quote.getCustomerId(), quote.getCustomerName(), quote.getCustomerTaxId(), true);
        var invoice = draft(quote.getCompanyId(), customer, today, 0, quote.getNotes(), quote.getLines(),
            IncomeType.OPERATIONS, actorId);
        invoice.fromQuote(quote);
        return repository.saveAndFlush(invoice);
    }

    /** Borrador de la próxima fecha de una factura recurrente, en la transacción que la avanza. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice createDraft(RecurringInvoice recurring) {
        var customer = new InvoiceCustomer(recurring.getCustomerId(), recurring.getCustomerName(),
            recurring.getCustomerTaxId(), true);
        var invoice = draft(recurring.getCompanyId(), customer, recurring.getNextDate(), recurring.getCreditDays(),
            recurring.getNotes(), recurring.getLines(), recurring.getIncomeType(), recurring.getCreatedBy());
        invoice.fromRecurring(recurring);
        return repository.saveAndFlush(invoice);
    }

    /** Sin guardar. Comprobante según el documento del cliente; {@code creditDays} 0 es de contado. */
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
            incomeType, null);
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
     * Bloquea la fila y aplica concurrencia optimista con la versión que leyó el cliente. Solo se editan borradores:
     * una factura emitida es inmutable. Emitir el borrador consume el siguiente NCF de la serie.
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
        issued(saved, mailing, command.electronicIssuer());
        return loaded(saved);
    }

    /**
     * Vuelve a enviar a la DGII una factura rechazada, con otro e-NCF y los datos actuales del cliente. No cuenta otra vez
     * para el plan ni mueve existencias.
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
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción, más los totales del filtro
     * completo ({@code null} sin {@code withTotals}). El orden desempata por número y por {@code id} para que la paginación sea estable.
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

    private void issued(Invoice saved, InvoiceMailing mailing, String electronicIssuer) {
        if (saved.getStatus() != InvoiceStatus.ISSUED) {
            return;
        }
        stockOutbox.issued(saved);
        saleOutbox.issued(saved);
        if (electronicIssuer != null) {
            // El correo sale cuando la DGII la acepta.
            electronicInvoices.issued(saved, electronicIssuer, mailing);
        } else if (mailing != null) {
            mailOutbox.issued(saved, mailing, null);
        }
    }

    static ServiceException alreadyIssued() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ISSUED);
    }

    /** También en un borrador: la cuenta elegida debe existir en la empresa. */
    private void requireActiveAccount(InvoiceCommand values) {
        var accountId = values.cashPayment().accountId();
        if (accountId != null) accounts.requireActive(values.companyId(), accountId, "paymentAccount");
    }

    /** El turno abierto de quien emite, si la venta es de contado y en efectivo. Sin turno, solo entra a la cuenta. */
    private Optional<CashSession> sessionForCash(InvoiceCommand values, UUID actorId) {
        return values.status() == InvoiceStatus.ISSUED
            ? cash.openForCash(values.companyId(), actorId, values.cashPayment().method()) : Optional.empty();
    }

    private void useQuotaIfIssued(InvoiceCommand values, int invoicesPerMonth) {
        if (values.status() == InvoiceStatus.ISSUED) {
            quota.use(values.companyId(), invoicesPerMonth);
        }
    }

    /** Sin valor en un borrador. */
    private AssignedNcf ncfIfIssued(InvoiceCommand values, String electronicIssuer) {
        return values.status() == InvoiceStatus.ISSUED
            ? ncfs.next(values.companyId(), values.receiptType(), electronicIssuer != null, values.issueDate())
            : new AssignedNcf(null, null);
    }

    private static void setIssuerIfIssued(Invoice invoice, InvoiceIssuer issuer) {
        if (issuer != null && invoice.getStatus() == InvoiceStatus.ISSUED) invoice.issuedBy(issuer);
    }

    /** Regla de la DGII: desde este monto la factura de consumo identifica al comprador, en el e-CF o en el 607. */
    private static void requireBuyerIfLarge(Invoice invoice) {
        if (invoice.getStatus() == InvoiceStatus.ISSUED && invoice.getCustomerTaxId() == null
                && invoice.getTotal().compareTo(BUYER_REQUIRED_FROM) >= 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, BUYER_REQUIRED);
        }
    }

    /** Las líneas son perezosas: se cargan antes de salir de la transacción ({@code open-in-view} está apagado). */
    private static Invoice loaded(Invoice invoice) {
        invoice.getLines().size();
        return invoice;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
