package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.DeleteOpeningReceivableRequest;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.OpeningReceivable;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ReceivableAging;
import com.sanigest.contract.billing.v1.ReceivableSort;
import com.sanigest.contract.billing.v1.ReceivableStatusFilter;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.GetReminderScheduleRequest;
import com.sanigest.contract.billing.v1.UpdateReminderScheduleRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderRequest;
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.ReceivableServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Cuentas por cobrar y cobros de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a
 * Billing Service, que valida el JWT y exige {@code RECEIVABLES_READ} (listado y ficha; el historial de cobros, además
 * {@code PAYMENTS_READ}) o {@code PAYMENTS_CREATE} (registrar un cobro). Aquí solo se valida la forma: tipos JSON,
 * obligatorios, valores de enums y propiedades permitidas. Importes, fechas, saldo y versión los valida el servicio.
 * Ver docs/receivable-api.md.
 * <p>
 * El cobro exige {@code Idempotency-Key} (UUID): tras un 504 el cliente puede repetirlo con la misma clave y recibe el
 * cobro ya registrado, sin duplicarlo.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class ReceivableGatewayController {

    static final String LISTED_MESSAGE = "Cuentas por cobrar obtenidas";
    static final String AGING_MESSAGE = "Antigüedad de saldos obtenida";
    static final String READ_MESSAGE = "Cuenta por cobrar obtenida";
    static final String BALANCES_MESSAGE = "Saldos obtenidos";
    static final String REGISTERED_MESSAGE = "Cobro registrado correctamente";
    static final String CHECKED_MESSAGE = "Archivo comprobado";
    static final String IMPORTED_MESSAGE = "Importación completada";
    static final String DELETED_MESSAGE = "Saldo inicial eliminado";
    private static final int MAX_REMINDER_DAYS = 10;
    static final String REMINDED_MESSAGE = "Recordatorio enviado";
    static final Set<String> OPENING_PROPERTIES = Set.of("customerTaxId", "customerName", "number", "issueDate", "dueDate", "balance",
        "itbis");
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_QUERY_LENGTH = 100;
    static final Set<String> PAYMENT_PROPERTIES = Set.of("amount", "paymentDate", "method", "account", "reference", "notes",
        "invoiceVersion", "isrWithheld", "itbisWithheld");

    private final ReceivableServiceClient client;

    public ReceivableGatewayController(ReceivableServiceClient client) {
        this.client = client;
    }

    /**
     * Listado paginado con {@code summary}; exige {@code RECEIVABLES_READ}. Filtros: {@code search}, {@code status}
     * (PENDING, PARTIAL, PAID, OVERDUE), {@code aging} (CURRENT, D1_30, D31_60, D61_90, D90_PLUS), {@code customerId},
     * {@code from}/{@code to} (AAAA-MM-DD sobre el vencimiento), {@code includePaid} y {@code sort} ({@code dueDate} por
     * defecto, {@code -dueDate} o {@code -balance}). Sin {@code status}, las pagadas se excluyen salvo con
     * {@code includePaid=true}. Lectura sin efectos: segura de reintentar.
     */
    @GetMapping("/receivables")
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "aging", required = false) String aging,
            @RequestParam(value = "customerId", required = false) String customerId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "includePaid", required = false) String includePaid,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("search: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListReceivablesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, ReceivableRestMapper::parseStatus,
                ReceivableStatusFilter.RECEIVABLE_STATUS_FILTER_UNSPECIFIED, ReceivableRestMapper.STATUSES))
            .setAging(shape.enumParam("aging", aging, ReceivableRestMapper::parseAging,
                ReceivableAging.RECEIVABLE_AGING_UNSPECIFIED, ReceivableRestMapper.AGINGS))
            .setCustomerId(customerId == null || customerId.isBlank() ? "" : shape.uuid("customerId", customerId.strip()))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setIncludePaid(shape.enumParam("includePaid", includePaid, ReceivableRestMapper::parseBoolean,
                Boolean.FALSE, ReceivableRestMapper.BOOLEANS))
            .setSort(shape.enumParam("sort", sort, ReceivableRestMapper::parseSort,
                ReceivableSort.RECEIVABLE_SORT_UNSPECIFIED, ReceivableRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListReceivables", observer -> client.listReceivables(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ReceivableRestMapper::receivables);
    }

    /**
     * Antigüedad de saldos: una fila por cliente con saldo, de mayor a menor, y el total en {@code summary}; exige
     * {@code RECEIVABLES_READ}. Segura de reintentar.
     */
    @GetMapping("/receivables/by-customer")
    public Mono<ResponseEntity<ApiResponse<?>>> byCustomer(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListReceivablesByCustomerRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListReceivablesByCustomer",
            observer -> client.listReceivablesByCustomer(request, authorization, observer),
            HttpStatus.OK, AGING_MESSAGE, ReceivableRestMapper::byCustomer);
    }

    /**
     * Saldo pendiente de los clientes de {@code customerIds} (UUID separados por comas, entre 1 y 100); exige
     * {@code RECEIVABLES_READ}. Es la columna "Balance pendiente" del listado de clientes: Customer Service no conoce las
     * facturas. Un cliente sin deuda, o que no existe en la empresa, llega con {@code "0.00"}. Segura de reintentar.
     */
    @GetMapping("/receivables/customer-balances")
    public Mono<ResponseEntity<ApiResponse<?>>> customerBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "customerIds", required = false) List<String> customerIds) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetCustomerBalancesRequest.newBuilder().setCompanyId(shape.companyId(companyId));
        if (customerIds == null || customerIds.isEmpty() || customerIds.size() > RequestShape.MAX_SIZE) {
            shape.add("customerIds: Debe tener entre 1 y " + RequestShape.MAX_SIZE + " elementos");
        } else {
            customerIds.forEach(id -> request.addCustomerIds(shape.uuid("customerIds", id.strip())));
        }
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetCustomerBalances",
            observer -> client.getCustomerBalances(request.build(), authorization, observer),
            HttpStatus.OK, BALANCES_MESSAGE, ReceivableRestMapper::balances);
    }

    /**
     * Ficha con {@code invoiceVersion} y el historial de cobros; exige {@code RECEIVABLES_READ}. 404 si la factura no
     * existe, es un borrador, es de contado o el id no es un UUID. Segura de reintentar.
     */
    @GetMapping("/receivables/{invoiceId}")
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetReceivableRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setInvoiceId(invoiceId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetReceivable", observer -> client.getReceivable(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, ReceivableRestMapper::detail);
    }

    /**
     * Registra un cobro de la factura; exige {@code PAYMENTS_CREATE}. Responde 201 con el recibo y el nuevo saldo,
     * también cuando la clave ya se había usado (es el mismo cobro). 409 si la factura ya está pagada o si
     * {@code invoiceVersion} no es la vigente. {@code isrWithheld} e {@code itbisWithheld} son lo que retuvo el cliente,
     * dentro de {@code amount}; si es todo el importe, van sin {@code method} ni {@code account}.
     */
    @PostMapping("/invoices/{invoiceId}/payments")
    public Mono<ResponseEntity<ApiResponse<?>>> registerPayment(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                key = shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            shape.onlyAllowed(json, PAYMENT_PROPERTIES);
            String amount = shape.requiredText(json, "amount");
            String paymentDate = shape.requiredText(json, "paymentDate");
            String isrWithheld = shape.optionalText(json, "isrWithheld");
            String itbisWithheld = shape.optionalText(json, "itbisWithheld");
            // Con retención el cobro puede ser solo la constancia, sin dinero: que falten método y cuenta lo juzga Billing
            boolean withheld = !isrWithheld.isEmpty() || !itbisWithheld.isEmpty();
            String method = withheld ? shape.optionalText(json, "method") : shape.requiredText(json, "method");
            var request = RegisterPaymentRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setInvoiceId(invoiceId)
                .setAmount(amount == null ? "" : amount)
                .setPaymentDate(paymentDate == null ? "" : paymentDate)
                .setMethod(method == null ? PaymentMethod.PAYMENT_METHOD_UNSPECIFIED
                    : shape.enumParam("method", method, ReceivableRestMapper::parseMethod,
                        PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, ReceivableRestMapper.METHODS))
                .setAccountId(withheld ? shape.optionalUuid(json, "account") : shape.requiredUuid(json, "account"))
                .setReference(shape.optionalText(json, "reference"))
                .setNotes(shape.optionalText(json, "notes"))
                .setInvoiceVersion(shape.requiredLong(json, "invoiceVersion"))
                .setIdempotencyKey(key)
                .setIsrWithheld(isrWithheld)
                .setItbisWithheld(itbisWithheld)
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("RegisterPayment", observer -> client.registerPayment(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, ReceivableRestMapper::registered);
        });
    }

    /**
     * Importa un lote de saldos iniciales (Excel leído en el navegador): {@code rows}, entre 1 y 100. Todo o nada; omite
     * los que ya existen (mismo cliente y número), así que repetirla no duplica. Con {@code validateOnly} solo comprueba.
     * Exige {@code RECEIVABLES_MANAGE}.
     */
    @PostMapping("/receivables/opening-balances/import")
    public Mono<ResponseEntity<ApiResponse<?>>> importOpeningBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = ImportOpeningReceivablesRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, OPENING_PROPERTIES,
                    ReceivableGatewayController::openingReceivable))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ImportOpeningReceivables", observer -> client.importOpeningReceivables(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportOpeningReceivablesResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /** La obligatoriedad la juzga el servicio: así un archivo recibe todos sus errores juntos. */
    private static OpeningReceivable openingReceivable(Map<String, Object> row, RequestShape shape) {
        return OpeningReceivable.newBuilder()
            .setCustomerTaxId(shape.optionalText(row, "customerTaxId"))
            .setCustomerName(shape.optionalText(row, "customerName"))
            .setNumber(shape.optionalText(row, "number"))
            .setIssueDate(shape.optionalText(row, "issueDate"))
            .setDueDate(shape.optionalText(row, "dueDate"))
            .setBalance(shape.optionalText(row, "balance"))
            .setItbis(shape.optionalText(row, "itbis"))
            .build();
    }

    /**
     * Borra un saldo inicial sin cobros; exige {@code RECEIVABLES_MANAGE}. 404 si no es un saldo inicial; 409 si ya tiene cobros.
     */
    @DeleteMapping("/receivables/opening-balances/{invoiceId}")
    public Mono<ResponseEntity<ApiResponse<?>>> deleteOpeningBalance(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = DeleteOpeningReceivableRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setInvoiceId(invoiceId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("DeleteOpeningReceivable", observer -> client.deleteOpeningReceivable(request, authorization, observer),
            HttpStatus.OK, DELETED_MESSAGE, (DeleteOpeningReceivableResponse r) -> null);
    }

    /**
     * Envía al cliente un recordatorio de pago por correo; exige {@code RECEIVABLES_MANAGE} y el plan Pro. Cuerpo:
     * {@code includeOverdue} (opcional) añade sus demás cuentas vencidas. Uno al día por cuenta: tras un 504, repetirlo no
     * envía otro correo.
     */
    @PostMapping("/receivables/{invoiceId}/reminders")
    public Mono<ResponseEntity<ApiResponse<?>>> remind(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("includeOverdue"));
            var request = SendCollectionReminderRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setInvoiceId(invoiceId).setIncludeOverdue(shape.optionalBoolean(json, "includeOverdue")).build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("SendCollectionReminder", observer -> client.sendCollectionReminder(request, authorization, observer),
                HttpStatus.OK, REMINDED_MESSAGE, ReceivableRestMapper::reminded);
        });
    }

    /** Recordatorios de cobro automáticos de la empresa. Exige {@code RECEIVABLES_MANAGE}. */
    @GetMapping("/receivables/reminder-schedule")
    public Mono<ResponseEntity<ApiResponse<?>>> reminderSchedule(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetReminderScheduleRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetReminderSchedule", observer -> client.getReminderSchedule(request, authorization, observer),
            HttpStatus.OK, "Recordatorios automáticos obtenidos", ReceivableRestMapper::schedule);
    }

    /** Cuerpo: {@code days}, la lista completa (vacía los desactiva). Activarlos exige el plan Pro. */
    @PutMapping("/receivables/reminder-schedule")
    public Mono<ResponseEntity<ApiResponse<?>>> updateReminderSchedule(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("days"));
            var request = UpdateReminderScheduleRequest.newBuilder().setCompanyId(shape.companyId(companyId));
            if (json.get("days") instanceof List<?> days && days.size() <= MAX_REMINDER_DAYS
                    && days.stream().allMatch(Integer.class::isInstance)) {
                days.forEach(day -> request.addDays((Integer) day));
            } else {
                shape.add("days: Debe ser una lista de hasta " + MAX_REMINDER_DAYS + " números enteros");
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateReminderSchedule",
                observer -> client.updateReminderSchedule(request.build(), authorization, observer), HttpStatus.OK,
                "Recordatorios automáticos guardados", ReceivableRestMapper::schedule);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
