package com.sanigest.billing.mappers;

import static com.sanigest.billing.utils.Texts.blankToNull;

import com.google.protobuf.Timestamp;
import com.sanigest.billing.dtos.CashPayment;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.FiscalSequences;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.dtos.InvoicePage;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.InvoiceTotals;
import com.sanigest.billing.dtos.UpdateInvoiceCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.InvoiceLine;
import com.sanigest.billing.entity.IssuerDetails;
import com.sanigest.billing.entity.SaleTaxes;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceListStatus;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceSort;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.enums.SimulatedResult;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.billing.service.InvoiceService;
import com.sanigest.billing.service.VoidedRangeService;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.InvoiceInput;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceProductType;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceSummary;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.contract.billing.v1.VoidedFiscalRange;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Traduce entre el contrato gRPC y el dominio. Interpreta la <b>forma</b> (UUID, fechas AAAA-MM-DD, decimales sin
 * signo ni exponente, enums) y después aplica {@link InvoicePolicy}; responde un único INVALID_ARGUMENT con todos los
 * errores ({@code campo: mensaje; ...}, rutas como {@code lines[0].quantity}). Un enum {@code UNSPECIFIED} es "sin
 * valor"; uno desconocido, un error.
 */
@Component
public class InvoiceGrpcMapper {

    /** Sin signo ni exponente; el número de decimales y los rangos los valida {@link InvoicePolicy}. */
    private static final Pattern DECIMAL = Pattern.compile("^\\d{1,18}(\\.\\d{1,10})?$");
    static final String INVALID_UUID = "Debe ser un UUID válido";
    static final String INVALID_DATE = "Debe ser una fecha AAAA-MM-DD";
    static final String INVALID_DECIMAL = "Debe ser un número decimal";

    private static final String STATUS = "INVOICE_STATUS_";
    private static final String RECEIPT_TYPE = "INVOICE_RECEIPT_TYPE_";
    private static final String PAYMENT_CONDITION = "INVOICE_PAYMENT_CONDITION_";
    private static final String METHOD = "PAYMENT_METHOD_";
    private static final String INCOME_TYPE = "INCOME_TYPE_";
    static final String PAYMENT_STATUS = "INVOICE_PAYMENT_STATUS_";
    private static final String PRODUCT_TYPE = "INVOICE_PRODUCT_TYPE_";

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public CreateInvoiceCommand toCommand(CreateInvoiceRequest request) {
        var errors = new ValidationErrors();
        var values = toValues(request.getInvoice(), errors);
        UUID key = uuid(request.getIdempotencyKey(), "idempotencyKey", errors);
        if (key == null) errors.reject("idempotencyKey", "Es obligatorio");
        throwIfInvalid(errors);
        return new CreateInvoiceCommand(values, key);
    }

    /**
     * Mismos campos y reglas que el alta.
     *
     * @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...}; NOT_FOUND si el id no es un UUID
     */
    public UpdateInvoiceCommand toCommand(UpdateInvoiceRequest request) {
        UUID id = toInvoiceId(request.getInvoiceId());
        var errors = new ValidationErrors();
        var values = toValues(request.getInvoice(), errors);
        if (request.getVersion() < 0) errors.reject("version", "No puede ser negativa");
        throwIfInvalid(errors);
        return new UpdateInvoiceCommand(id, request.getVersion(), values);
    }

    /**
     * Un id que no es un UUID no identifica a ninguna factura: NOT_FOUND, como cualquier otra inexistente. Se exige la
     * forma canónica de 36 caracteres ({@code UUID.fromString} acepta formas abreviadas).
     */
    public UUID toInvoiceId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, InvoiceService.NOT_FOUND);
        return id;
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public InvoiceQuery toQuery(ListInvoicesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > InvoiceQuery.MAX_PAGE) {
            errors.reject("page", "Debe estar entre 0 y " + InvoiceQuery.MAX_PAGE);
        }
        int size = request.getSize() == 0 ? InvoiceQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > InvoiceQuery.MAX_SIZE) {
            errors.reject("size", "Debe estar entre 1 y " + InvoiceQuery.MAX_SIZE);
        }
        String text = request.getQuery().strip();
        if (text.length() > InvoiceQuery.MAX_TEXT) {
            errors.reject("query", "Debe tener como máximo " + InvoiceQuery.MAX_TEXT + " caracteres");
        }
        LocalDate from = date(request.getFrom(), "from", errors);
        LocalDate to = date(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) {
            errors.reject("from", "Debe ser anterior o igual a to");
        }
        var query = new InvoiceQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(InvoiceListStatus.class, request.getStatus(), "INVOICE_LIST_STATUS_", null, "status", errors),
            toDomain(PaymentCondition.class, request.getPaymentCondition(), PAYMENT_CONDITION, null,
                "paymentCondition", errors),
            from, to,
            toDomain(InvoiceSort.class, request.getSort(), "INVOICE_SORT_", InvoiceSort.ISSUE_DATE_DESC, "sort",
                errors));
        throwIfInvalid(errors);
        return query;
    }

    private InvoiceCommand toValues(InvoiceInput input, ValidationErrors errors) {
        if (input.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var values = new InvoiceCommand(
            input.getCompanyId(),
            uuid(input.getCustomerId(), "customerId", errors),
            toDomain(InvoiceReceiptType.class, input.getReceiptType(), RECEIPT_TYPE, null, "receiptType", errors),
            toDomain(PaymentCondition.class, input.getPaymentCondition(), PAYMENT_CONDITION, null,
                "paymentCondition", errors),
            date(input.getIssueDate(), "issueDate", errors),
            date(input.getDueDate(), "dueDate", errors),
            blankToNull(input.getNotes()),
            toDomain(InvoiceStatus.class, input.getStatus(), STATUS, null, "status", errors),
            lines(input.getLinesList(), errors),
            new CashPayment(
                toDomain(PaymentMethod.class, input.getPaymentMethod(), METHOD, null, "paymentMethod", errors),
                uuid(input.getPaymentAccountId(), "paymentAccount", errors),
                blankToNull(input.getPaymentReference())),
            incomeType(input.getIncomeType(), errors),
            taxes(input.getTaxes(), errors));
        InvoicePolicy.validate(values, errors);
        return values;
    }

    /** Sin valor, {@code null}: por operaciones. */
    static IncomeType incomeType(com.sanigest.contract.billing.v1.IncomeType value, ValidationErrors errors) {
        return toDomain(IncomeType.class, value, INCOME_TYPE, null, "incomeType", errors);
    }

    static com.sanigest.contract.billing.v1.IncomeType incomeType(IncomeType value) {
        return proto(com.sanigest.contract.billing.v1.IncomeType.class, INCOME_TYPE, value);
    }

    /** Lo ausente es cero. */
    private static SaleTaxes taxes(com.sanigest.contract.billing.v1.SaleTaxes t, ValidationErrors errors) {
        return new SaleTaxes(decimal(t.getSelectiveTax(), "taxes.selectiveTax", errors),
            decimal(t.getOtherTaxes(), "taxes.otherTaxes", errors), decimal(t.getLegalTip(), "taxes.legalTip", errors));
    }

    static com.sanigest.contract.billing.v1.SaleTaxes taxes(SaleTaxes t) {
        return com.sanigest.contract.billing.v1.SaleTaxes.newBuilder().setSelectiveTax(money(t.selectiveTax()))
            .setOtherTaxes(money(t.otherTaxes())).setLegalTip(money(t.legalTip())).build();
    }

    static List<InvoiceLineCommand> lines(List<InvoiceLineInput> input, ValidationErrors errors) {
        var lines = new ArrayList<InvoiceLineCommand>();
        for (int i = 0; i < input.size(); i++) {
            lines.add(line(input.get(i), "lines[" + i + "].", errors));
        }
        return lines;
    }

    private static InvoiceLineCommand line(InvoiceLineInput line, String path, ValidationErrors errors) {
        BigDecimal discount = decimal(line.getDiscountPercent(), path + "discountPercent", errors);
        return new InvoiceLineCommand(
            uuid(line.getProductId(), path + "productId", errors),
            decimal(line.getQuantity(), path + "quantity", errors),
            decimal(line.getUnitPrice(), path + "unitPrice", errors),
            // Sin descuento es 0, salvo que el valor enviado sea inválido (ya informado).
            discount == null && line.getDiscountPercent().isBlank() ? BigDecimal.ZERO : discount,
            decimal(line.getItbisRate(), path + "itbisRate", errors),
            line.getItbisExempt());
    }

    /** @param electronic su envío a la DGII; {@code null} si no es electrónica */
    public InvoiceResponse toResponse(Invoice i, com.sanigest.billing.entity.ElectronicInvoice electronic) {
        var response = toResponse(i);
        if (electronic == null) {
            return response;
        }
        return response.toBuilder().setElectronic(electronic(electronic)).build();
    }

    static com.sanigest.contract.billing.v1.ElectronicInvoice electronic(
            com.sanigest.billing.entity.ElectronicInvoice electronic) {
        var detail = com.sanigest.contract.billing.v1.ElectronicInvoice.newBuilder()
            .setStatus(electronicStatus(electronic))
            .setMessage(orEmpty(electronic.getMessage()))
            .setSecurityCode(orEmpty(electronic.getSecurityCode()))
            .setQrUrl(orEmpty(electronic.getQrUrl()))
            .setSimulated(electronic.isSimulated());
        if (electronic.getSignedAt() != null) detail.setSignedAt(timestamp(electronic.getSignedAt()));
        return detail.build();
    }

    /** Añade a cada fila del listado su estado ante la DGII. */
    public ListInvoicesResponse withElectronicStatus(ListInvoicesResponse response,
            Map<UUID, com.sanigest.billing.entity.ElectronicInvoice> electronic) {
        if (electronic.isEmpty()) {
            return response;
        }
        var builder = response.toBuilder();
        for (var row : builder.getInvoicesBuilderList()) {
            var found = electronic.get(UUID.fromString(row.getId()));
            if (found != null) row.setElectronicStatus(electronicStatus(found));
        }
        return builder.build();
    }

    private static ElectronicInvoiceStatus electronicStatus(com.sanigest.billing.entity.ElectronicInvoice electronic) {
        return proto(ElectronicInvoiceStatus.class, "ELECTRONIC_INVOICE_STATUS_", electronic.getStatus());
    }

    public FiscalSequencesResponse toResponse(FiscalSequences view) {
        var builder = FiscalSequencesResponse.newBuilder().setElectronicAvailable(view.electronicAvailable())
            .setSimulatedResult(view.simulatedResult() == null ? "" : view.simulatedResult().name());
        for (var s : view.sequences()) {
            builder.addSequences(com.sanigest.contract.billing.v1.FiscalSequence.newBuilder().setSeries(s.series())
                .setNext(s.next()).setRangeEnd(s.rangeEnd() == null ? 0 : s.rangeEnd())
                .setExpiresOn(s.expiresOn() == null ? "" : s.expiresOn().toString()));
        }
        for (var v : view.voids()) {
            var range = VoidedFiscalRange.newBuilder().setId(v.getId().toString()).setSeries(v.getSeries())
                .setFrom(v.getFrom()).setTo(v.getTo()).setReason(v.getReason()).setCreatedBy(v.getCreatedByName())
                .setCreatedAt(timestamp(v.getCreatedAt())).setMessage(v.getMessage() == null ? "" : v.getMessage())
                .setDgiiType(v.getType() == null ? "" : v.getType().code());
            if (v.getStatus() != null) {
                range.setStatus(ElectronicInvoiceStatus.valueOf("ELECTRONIC_INVOICE_STATUS_" + v.getStatus().name()));
            }
            builder.addVoids(range);
        }
        return builder.build();
    }

    /** @throws ServiceException NOT_FOUND si no es un UUID, como una anulación que no existe */
    public UUID toVoidId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.NOT_FOUND, VoidedRangeService.NOT_FOUND);
        }
    }

    /** @throws ServiceException INVALID_ARGUMENT si no es AAAA-MM-DD; {@code null} si está vacía */
    public LocalDate toExpiresOn(String value) {
        var errors = new ValidationErrors();
        var date = date(value, "expiresOn", errors);
        throwIfInvalid(errors);
        return date;
    }

    public SimulatedResult toSimulatedResult(String value) {
        var errors = new ValidationErrors();
        var result = value.isBlank() ? null : errors.parseEnum(SimulatedResult.class, value, "result");
        if (value.isBlank()) errors.reject("result", "Es obligatorio");
        throwIfInvalid(errors);
        return result;
    }

    public InvoiceResponse toResponse(Invoice i) {
        var builder = InvoiceResponse.newBuilder()
            .setId(i.getId().toString())
            .setCompanyId(i.getCompanyId())
            .setNumber(i.getNumber())
            .setStatus(proto(com.sanigest.contract.billing.v1.InvoiceStatus.class, STATUS, i.getStatus()))
            .setReceiptType(proto(com.sanigest.contract.billing.v1.InvoiceReceiptType.class, RECEIPT_TYPE,
                i.getReceiptType()))
            .setNcf(orEmpty(i.getNcf()))
            .setCustomerId(i.getCustomerId().toString())
            .setCustomerName(i.getCustomerName())
            .setCustomerTaxId(orEmpty(i.getCustomerTaxId()))
            .setIssuerName(orEmpty(i.getIssuerName()))
            .setIssuerTaxId(orEmpty(i.getIssuerTaxId()))
            .setPaymentCondition(proto(InvoicePaymentCondition.class, PAYMENT_CONDITION, i.getPaymentCondition()))
            .setIssueDate(i.getIssueDate().toString())
            .setDueDate(i.getDueDate() == null ? "" : i.getDueDate().toString())
            .setNotes(orEmpty(i.getNotes()))
            .setPaymentAccountId(i.getPaymentAccountId() == null ? "" : i.getPaymentAccountId().toString())
            .setPaymentReference(orEmpty(i.getPaymentReference()))
            .setSubtotal(money(i.getSubtotal()))
            .setDiscount(money(i.getDiscount()))
            .setItbis(money(i.getItbis()))
            .setTotal(money(i.getTotal()))
            .setBalance(money(i.getBalance()))
            .setCredited(money(i.getCredited()))
            .setIsrWithheld(money(i.getIsrWithheld()))
            .setItbisWithheld(money(i.getItbisWithheld()))
            .setIncomeType(incomeType(i.getIncomeType()))
            .setTaxes(taxes(i.getTaxes()))
            .setPaymentStatus(paymentStatus(i))
            .setCreatedBy(i.getCreatedBy().toString())
            .setVersion(i.getVersion());
        if (i.getIssuerDetails() != null) builder.setIssuer(issuer(i.getIssuerDetails()));
        if (i.getQuoteId() != null) builder.setQuoteId(i.getQuoteId().toString()).setQuoteNumber(i.getQuoteNumber());
        if (i.getRecurringInvoiceId() != null) builder.setRecurringInvoiceId(i.getRecurringInvoiceId().toString());
        if (i.getNcfExpiresOn() != null) builder.setNcfExpiresOn(i.getNcfExpiresOn().toString());
        if (i.getPaymentMethod() != null) {
            builder.setPaymentMethod(proto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD,
                i.getPaymentMethod()));
        }
        for (InvoiceLine line : i.getLines()) {
            builder.addLines(line(line));
        }
        if (i.getCreatedAt() != null) builder.setCreatedAt(timestamp(i.getCreatedAt()));
        if (i.getUpdatedAt() != null) builder.setUpdatedAt(timestamp(i.getUpdatedAt()));
        return builder.build();
    }

    static com.sanigest.contract.billing.v1.IssuerDetails issuer(IssuerDetails d) {
        return com.sanigest.contract.billing.v1.IssuerDetails.newBuilder().setLegalName(orEmpty(d.legalName()))
            .setAddress(orEmpty(d.address())).setMunicipality(orEmpty(d.municipality()))
            .setProvince(orEmpty(d.province())).setEmail(orEmpty(d.email())).build();
    }

    static com.sanigest.contract.billing.v1.InvoiceLine line(InvoiceLine line) {
        return com.sanigest.contract.billing.v1.InvoiceLine.newBuilder()
            .setProductId(line.getProductId().toString())
            .setProductName(line.getProductName())
            .setProductType(proto(InvoiceProductType.class, PRODUCT_TYPE, line.getProductType()))
            .setQuantity(quantity(line.getQuantity()))
            .setUnitPrice(money(line.getUnitPrice()))
            .setDiscountPercent(money(line.getDiscountPercent()))
            .setItbisRate(money(line.getItbisRate()))
            .setItbisExempt(line.isItbisExempt())
            .setSubtotal(money(line.getSubtotal()))
            .setDiscount(money(line.getDiscount()))
            .setItbis(money(line.getItbis()))
            .setTotal(money(line.getTotal()))
            .setUnit(orEmpty(line.getUnit())).build();
    }

    public InvoiceSummary toSummary(Invoice i) {
        return InvoiceSummary.newBuilder()
            .setId(i.getId().toString())
            .setNumber(i.getNumber())
            .setCustomerId(i.getCustomerId().toString())
            .setCustomerName(i.getCustomerName())
            .setIssueDate(i.getIssueDate().toString())
            .setDueDate(i.getDueDate() == null ? "" : i.getDueDate().toString())
            .setPaymentCondition(proto(InvoicePaymentCondition.class, PAYMENT_CONDITION, i.getPaymentCondition()))
            .setTotal(money(i.getTotal()))
            .setBalance(money(i.getBalance()))
            .setCredited(money(i.getCredited()))
            .setPaymentStatus(paymentStatus(i))
            .setStatus(proto(com.sanigest.contract.billing.v1.InvoiceStatus.class, STATUS, i.getStatus()))
            .build();
    }

    public ListInvoicesResponse toListResponse(InvoicePage<InvoiceSummary> result) {
        var page = result.page();
        InvoiceTotals totals = result.totals();
        var response = ListInvoicesResponse.newBuilder()
            .addAllInvoices(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()));
        if (totals != null) {
            response.setSummary(com.sanigest.contract.billing.v1.InvoiceTotals.newBuilder()
                .setInvoiced(money(totals.invoiced()))
                .setCollected(money(totals.collected()))
                .setOutstanding(money(totals.outstanding()))
                .setCount(totals.count()));
        }
        return response.build();
    }

    /** Compartidos con {@link ReceivableGrpcMapper}: mismas reglas de forma en todo el servicio. */
    static InvoicePaymentStatus paymentStatus(Invoice i) {
        return i.getPaymentStatus() == null ? InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED
            : proto(InvoicePaymentStatus.class, PAYMENT_STATUS, i.getPaymentStatus());
    }

    static void throwIfInvalid(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Vacío ⇒ {@code null}; un valor que no es un UUID canónico se informa en {@code field}. */
    static UUID uuid(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        UUID id = canonicalUuid(value.strip());
        if (id == null) errors.reject(field, INVALID_UUID);
        return id;
    }

    static UUID canonicalUuid(String value) {
        if (value == null) return null;
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException ignored) {
            // inválido
        }
        return null;
    }

    static LocalDate date(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            errors.reject(field, INVALID_DATE);
            return null;
        }
    }

    static BigDecimal decimal(String value, String field, ValidationErrors errors) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        if (!DECIMAL.matcher(text).matches()) {
            errors.reject(field, INVALID_DECIMAL);
            return null;
        }
        return new BigDecimal(text);
    }

    /** Los enums del contrato llevan prefijo ({@code INVOICE_STATUS_DRAFT}); los del dominio no. */
    static <E extends Enum<E>> E toDomain(Class<E> type, Enum<?> proto, String prefix, E fallback,
            String field, ValidationErrors errors) {
        String name = proto.name();
        if (name.equals(prefix + "UNSPECIFIED")) return fallback;
        String value = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return errors.parseEnum(type, value, field);
    }

    static <P extends Enum<P>> P proto(Class<P> type, String prefix, Enum<?> domain) {
        return Enum.valueOf(type, prefix + domain.name());
    }

    /** Dinero, porcentajes y tasas: siempre con 2 decimales ({@code "18.00"}). */
    static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    /** Cantidad sin ceros a la derecha ({@code "2"}, {@code "2.5"}). */
    private static String quantity(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString();
    }

    static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
