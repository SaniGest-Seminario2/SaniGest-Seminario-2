package com.sanigest.gateway.controllers.movement;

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
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.movement.ReconciliationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.movement.ReconciliationRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
    @ResponseBodyType(ReconciliationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetReconciliationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setAccountId(accountId)
            .setFrom(parseText(from)).setTo(parseText(to))
            .setStatus(validator.enumParam("status", status, ReconciliationRestMapper::parseStatus,
                StatementLineStatus.STATEMENT_LINE_STATUS_UNSPECIFIED, ReconciliationRestMapper.STATUSES))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetReconciliation", observer -> client.getReconciliation(request, authorization, observer),
            HttpStatus.OK, "Reconciliation retrieved", ReconciliationRestMapper::toReconciliation);
    }

    /** The account's unreconciled movements. {@code search} searches number, concept and reference. */
    @GetMapping("/movements")
    @ResponseBodyType(ReconciliationBody.MovementPage.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listUnreconciledMovements(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        if (parseText(search).length() > MAX_TEXT) validator.add("search: maxCharactersExceeded(max=" + MAX_TEXT + ")");
        var request = ListUnreconciledMovementsRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setAccountId(accountId).setFrom(parseText(from)).setTo(parseText(to)).setQuery(parseText(search))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListUnreconciledMovements",
            observer -> client.listUnreconciledMovements(request, authorization, observer),
            HttpStatus.OK, "Movements retrieved", ReconciliationRestMapper::toMovements);
    }

    /** A batch of the bank statement, all or nothing. It skips what already exists; with {@code validateOnly} it only checks. */
    @PostMapping("/statement-lines/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importStatement(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = ImportStatementRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setAccountId(accountId)
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, ROW_PROPERTIES,
                    ReconciliationGatewayController::parseRow))
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("ImportStatement", observer -> client.importStatement(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? "Bank statement checked" : "Bank statement imported",
                (ImportStatementResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /** Deletes the period's unreconciled lines. */
    @DeleteMapping("/statement-lines")
    @ResponseBodyType(ReconciliationBody.Count.class)
    public Mono<ResponseEntity<ApiResponse<?>>> deleteLines(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ReconciliationPeriodRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setAccountId(accountId).setFrom(parseText(from)).setTo(parseText(to)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("DeleteStatementLines", observer -> client.deleteStatementLines(request, authorization, observer),
            HttpStatus.OK, "Lines deleted", ReconciliationRestMapper::count);
    }

    /** Reconciles the line with the given movements, which must add up to its amount. 409 if something was already reconciled. */
    @PutMapping("/statement-lines/{lineId}/movements")
    @ResponseBodyType(ReconciliationBody.Line.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reconcile(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId, @PathVariable("lineId") String lineId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, RECONCILE_PROPERTIES);
            var request = ReconcileLineRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setAccountId(accountId)
                .setLineId(lineId).addAllMovementIds(validator.requiredTextList(json, "movementIds", MAX_MOVEMENTS))
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("ReconcileLine", observer -> client.reconcileLine(request, authorization, observer),
                HttpStatus.OK, "Line reconciled", ReconciliationRestMapper::toLine);
        });
    }

    /** Undoes the line's reconciliation. Repeating it gives the same result. */
    @DeleteMapping("/statement-lines/{lineId}/movements")
    @ResponseBodyType(ReconciliationBody.Line.class)
    public Mono<ResponseEntity<ApiResponse<?>>> undo(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId, @PathVariable("lineId") String lineId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = UndoReconciliationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setAccountId(accountId).setLineId(lineId).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("UndoReconciliation", observer -> client.undoReconciliation(request, authorization, observer),
            HttpStatus.OK, "Reconciliation undone", ReconciliationRestMapper::toLine);
    }

    /** Reconciles all the matches proposed for the period. */
    @PostMapping("/suggestions")
    @ResponseBodyType(ReconciliationBody.Count.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reconcileSuggested(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, PERIOD_PROPERTIES);
            var request = ReconciliationPeriodRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setAccountId(accountId).setFrom(validator.optionalText(json, "from"))
                .setTo(validator.optionalText(json, "to")).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("ReconcileSuggested", observer -> client.reconcileSuggested(request, authorization, observer),
                HttpStatus.OK, "Matches reconciled", ReconciliationRestMapper::count);
        });
    }

    /** The service judges what is required: that way a file gets all its errors together. */
    private static StatementRow parseRow(Map<String, Object> row, RequestValidator validator) {
        return StatementRow.newBuilder().setDate(validator.optionalText(row, "date"))
            .setDescription(validator.optionalText(row, "description"))
            .setReference(validator.optionalText(row, "reference"))
            .setAmount(validator.optionalText(row, "amount")).setOccurrence(validator.optionalInt(row, "occurrence"))
            .build();
    }

    private static String parseText(String value) {
        return value == null ? "" : value.strip();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
