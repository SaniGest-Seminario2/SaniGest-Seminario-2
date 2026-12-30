package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.GetReconciliationRequest;
import com.sanigest.contract.billing.v1.ImportStatementRequest;
import com.sanigest.contract.billing.v1.ImportStatementResponse;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsRequest;
import com.sanigest.contract.billing.v1.ReconcileLineRequest;
import com.sanigest.contract.billing.v1.ReconciliationPeriodRequest;
import com.sanigest.contract.billing.v1.StatementLineStatus;
import com.sanigest.contract.billing.v1.StatementRow;
import com.sanigest.contract.billing.v1.UndoReconciliationRequest;
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.dtos.ReconciliationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ReconciliationRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.ReconciliationServiceClient;
import com.sanigest.http.response.ApiResponse;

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
 * REST API of an account's bank reconciliation. Billing Service authorizes: {@code FINANCE_READ} to query and
 * {@code FINANCE_MANAGE} for the rest. Only the form is validated here. See docs/bank-reconciliation.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/money-accounts/{accountId}/reconciliation")
public class ReconciliationGatewayController {

    static final Set<String> ROW_PROPERTIES = Set.of("date", "description", "reference", "amount", "occurrence");
    static final Set<String> RECONCILE_PROPERTIES = Set.of("movementIds");
    static final Set<String> PERIOD_PROPERTIES = Set.of("from", "to");
    static final int MAX_MOVEMENTS = 100;
    static final int MAX_TEXT = 100;

    private final ReconciliationServiceClient client;

    public ReconciliationGatewayController(ReconciliationServiceClient client) {
        this.client = client;
    }

    /** Lines of the period with what was reconciled or proposed, and their summary. {@code from} and {@code to} are required. */
    @GetMapping
    @Returns(ReconciliationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetReconciliationRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setAccountId(accountId)
            .setFrom(text(from)).setTo(text(to))
            .setStatus(shape.enumParam("status", status, ReconciliationRestMapper::parseStatus,
                StatementLineStatus.STATEMENT_LINE_STATUS_UNSPECIFIED, ReconciliationRestMapper.STATUSES))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetReconciliation", observer -> client.getReconciliation(request, authorization, observer),
            HttpStatus.OK, "Conciliación obtenida", ReconciliationRestMapper::reconciliation);
    }

    /** The account's unreconciled movements. {@code search} searches number, concept and reference. */
    @GetMapping("/movements")
    @Returns(ReconciliationBody.MovementPage.class)
    public Mono<ResponseEntity<ApiResponse<?>>> movements(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        if (text(search).length() > MAX_TEXT) shape.add("search: No debe superar " + MAX_TEXT + " caracteres");
        var request = ListUnreconciledMovementsRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setAccountId(accountId).setFrom(text(from)).setTo(text(to)).setQuery(text(search))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListUnreconciledMovements",
            observer -> client.listUnreconciledMovements(request, authorization, observer),
            HttpStatus.OK, "Movimientos obtenidos", ReconciliationRestMapper::movements);
    }

    /** A batch of the bank statement, all or nothing. It skips what already exists; with {@code validateOnly} it only checks. */
    @PostMapping("/statement-lines/import")
    @Returns(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importStatement(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = ImportStatementRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setAccountId(accountId)
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, ROW_PROPERTIES, ReconciliationGatewayController::row))
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("ImportStatement", observer -> client.importStatement(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? "Estado de cuenta comprobado" : "Estado de cuenta importado",
                (ImportStatementResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /** Deletes the period's unreconciled lines. */
    @DeleteMapping("/statement-lines")
    @Returns(ReconciliationBody.Count.class)
    public Mono<ResponseEntity<ApiResponse<?>>> deleteLines(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = ReconciliationPeriodRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setAccountId(accountId).setFrom(text(from)).setTo(text(to)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("DeleteStatementLines", observer -> client.deleteStatementLines(request, authorization, observer),
            HttpStatus.OK, "Líneas eliminadas", ReconciliationRestMapper::count);
    }

    /** Reconciles the line with the given movements, which must add up to its amount. 409 if something was already reconciled. */
    @PutMapping("/statement-lines/{lineId}/movements")
    @Returns(ReconciliationBody.Line.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reconcile(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId, @PathVariable("lineId") String lineId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, RECONCILE_PROPERTIES);
            var request = ReconcileLineRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setAccountId(accountId)
                .setLineId(lineId).addAllMovementIds(shape.requiredTextList(json, "movementIds", MAX_MOVEMENTS)).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("ReconcileLine", observer -> client.reconcileLine(request, authorization, observer),
                HttpStatus.OK, "Línea conciliada", ReconciliationRestMapper::line);
        });
    }

    /** Undoes the line's reconciliation. Repeating it gives the same result. */
    @DeleteMapping("/statement-lines/{lineId}/movements")
    @Returns(ReconciliationBody.Line.class)
    public Mono<ResponseEntity<ApiResponse<?>>> undo(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId, @PathVariable("lineId") String lineId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = UndoReconciliationRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setAccountId(accountId).setLineId(lineId).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("UndoReconciliation", observer -> client.undoReconciliation(request, authorization, observer),
            HttpStatus.OK, "Conciliación deshecha", ReconciliationRestMapper::line);
    }

    /** Reconciles all the matches proposed for the period. */
    @PostMapping("/suggestions")
    @Returns(ReconciliationBody.Count.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reconcileSuggested(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, PERIOD_PROPERTIES);
            var request = ReconciliationPeriodRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setAccountId(accountId).setFrom(shape.optionalText(json, "from")).setTo(shape.optionalText(json, "to")).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("ReconcileSuggested", observer -> client.reconcileSuggested(request, authorization, observer),
                HttpStatus.OK, "Coincidencias conciliadas", ReconciliationRestMapper::count);
        });
    }

    /** The service judges what is required: that way a file gets all its errors together. */
    private static StatementRow row(Map<String, Object> row, RequestShape shape) {
        return StatementRow.newBuilder().setDate(shape.optionalText(row, "date"))
            .setDescription(shape.optionalText(row, "description")).setReference(shape.optionalText(row, "reference"))
            .setAmount(shape.optionalText(row, "amount")).setOccurrence(shape.optionalInt(row, "occurrence")).build();
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
