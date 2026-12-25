package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.contract.company.v1.ExtendTrialRequest;
import com.sanigest.contract.company.v1.GetPlatformSummaryRequest;
import com.sanigest.contract.company.v1.ListPlatformAccessesRequest;
import com.sanigest.contract.company.v1.ListPlatformCompaniesRequest;
import com.sanigest.contract.company.v1.ListPlatformCompaniesResponse;
import com.sanigest.contract.company.v1.ListPlatformPaymentsRequest;
import com.sanigest.contract.company.v1.OpenPlatformCompanyRequest;
import com.sanigest.contract.company.v1.PlatformCompany;
import com.sanigest.contract.company.v1.PlatformCompanyDetailResponse;
import com.sanigest.contract.company.v1.SetCompanySuspensionRequest;
import com.sanigest.contract.company.v1.SetComplimentaryPlanRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.PlatformRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.PlatformUsageServiceClient;
import com.sanigest.grpc.company.PlatformServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.stub.StreamObserver;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Panel de plataforma, solo para los dueños de SaniGest (docs/platform-panel.md). Company Service y Billing Service
 * exigen el rol {@code PLATFORM_ADMIN} y la verificación en dos pasos, y Company Service anota cada acceso. Las facturas
 * emitidas en el mes las cuenta Billing Service: si no responde, el resto se muestra igual.
 */
@RestController
@RequestMapping("/platform")
public class PlatformGatewayController {

    private static final int MAX_QUERY_LENGTH = 100;

    private final PlatformServiceClient client;
    private final PlatformUsageServiceClient usage;

    public PlatformGatewayController(PlatformServiceClient client, PlatformUsageServiceClient usage) {
        this.client = client;
        this.usage = usage;
    }

    @GetMapping("/summary")
    public Mono<ResponseEntity<ApiResponse<?>>> summary(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return unary("GetPlatformSummary",
            observer -> client.getPlatformSummary(GetPlatformSummaryRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Resumen obtenido", PlatformRestMapper::summary);
    }

    /** Filtros: {@code q}, {@code status}, {@code plan} y {@code situation}; sus valores los valida el servicio. */
    @GetMapping("/companies")
    public Mono<ResponseEntity<ApiResponse<?>>> companies(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", defaultValue = "") String q,
            @RequestParam(value = "status", defaultValue = "") String status,
            @RequestParam(value = "plan", defaultValue = "") String plan,
            @RequestParam(value = "situation", defaultValue = "") String situation) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        if (q.strip().length() > MAX_QUERY_LENGTH) {
            shape.add("q: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListPlatformCompaniesRequest.newBuilder().setPage(page(shape, page)).setSize(size(shape, size))
            .setQuery(q.strip()).setStatus(status).setPlan(plan).setSituation(situation).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return withInvoices(GatewayGrpcCalls.<ListPlatformCompaniesResponse>unary("ListPlatformCompanies",
                observer -> client.listPlatformCompanies(request, authorization, observer), HttpStatus.OK,
                "Empresas obtenidas", r -> r),
            ListPlatformCompaniesResponse.class,
            r -> r.getCompaniesList().stream().map(PlatformCompany::getCompanyId).toList(), authorization,
            PlatformRestMapper::companies);
    }

    /** POST porque deja constancia: el motivo va en el cuerpo, nunca en la URL. Cuerpo: {@code {reason}}. */
    @PostMapping("/companies/{companyId}/open")
    public Mono<ResponseEntity<ApiResponse<?>>> open(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("reason"));
            long id = shape.companyId(companyId);
            String reason = shape.requiredText(json, "reason");
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = OpenPlatformCompanyRequest.newBuilder().setCompanyId(id).setReason(reason).build();
            return withInvoices(GatewayGrpcCalls.<PlatformCompanyDetailResponse>unary("OpenPlatformCompany",
                    observer -> client.openPlatformCompany(request, authorization, observer), HttpStatus.OK,
                    "Empresa obtenida", r -> r),
                PlatformCompanyDetailResponse.class, r -> List.of(id), authorization, PlatformRestMapper::detail);
        });
    }

    /** Da o quita el plan Pro sin costo. Cuerpo: {@code {complimentary, reason}}. */
    @PutMapping("/companies/{companyId}/complimentary")
    public Mono<ResponseEntity<ApiResponse<?>>> complimentary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "complimentary", RequestShape::requiredBoolean,
            "SetComplimentaryPlan", "Plan actualizado", (id, complimentary, reason, observer) -> client.setComplimentaryPlan(
                SetComplimentaryPlanRequest.newBuilder().setCompanyId(id).setComplimentary(complimentary).setReason(reason)
                    .build(), authorization, observer));
    }

    /** Extiende la prueba hasta el final de ese día. Cuerpo: {@code {endsOn, reason}}, con la fecha AAAA-MM-DD. */
    @PutMapping("/companies/{companyId}/trial")
    public Mono<ResponseEntity<ApiResponse<?>>> trial(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "endsOn", RequestShape::requiredText,
            "ExtendTrial", "Prueba extendida", (id, endsOn, reason, observer) -> client.extendTrial(
                ExtendTrialRequest.newBuilder().setCompanyId(id).setEndsOn(endsOn).setReason(reason).build(),
                authorization, observer));
    }

    /** Suspende o reactiva. Cuerpo: {@code {suspended, reason}}. */
    @PutMapping("/companies/{companyId}/suspension")
    public Mono<ResponseEntity<ApiResponse<?>>> suspension(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "suspended", RequestShape::requiredBoolean,
            "SetCompanySuspension", "Empresa actualizada", (id, suspended, reason, observer) -> client.setCompanySuspension(
                SetCompanySuspensionRequest.newBuilder().setCompanyId(id).setSuspended(suspended).setReason(reason).build(),
                authorization, observer));
    }

    private interface FieldReader<V> {
        V read(RequestShape shape, Map<String, Object> json, String field);
    }

    private interface Change<V> {
        void send(long companyId, V value, String reason, StreamObserver<PlatformCompanyDetailResponse> observer);
    }

    /** Un cambio sobre una empresa: un dato y su motivo. Devuelve la ficha ya cambiada. */
    private <V> Mono<ResponseEntity<ApiResponse<?>>> change(String companyId, String authorization,
            Mono<Map<String, Object>> body, String field, FieldReader<V> reader, String operation, String message,
            Change<V> change) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of(field, "reason"));
            long id = shape.companyId(companyId);
            V value = reader.read(shape, json, field);
            String reason = shape.requiredText(json, "reason");
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return withInvoices(GatewayGrpcCalls.<PlatformCompanyDetailResponse>unary(operation,
                    observer -> change.send(id, value, reason, observer), HttpStatus.OK, message, r -> r),
                PlatformCompanyDetailResponse.class, r -> List.of(id), authorization, PlatformRestMapper::detail);
        });
    }

    /** Filtro: {@code result} (APPROVED, DECLINED). */
    @GetMapping("/payments")
    public Mono<ResponseEntity<ApiResponse<?>>> payments(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "result", defaultValue = "") String result) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListPlatformPaymentsRequest.newBuilder().setPage(page(shape, page)).setSize(size(shape, size))
            .setResult(result).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListPlatformPayments", observer -> client.listPlatformPayments(request, authorization, observer),
            HttpStatus.OK, "Cobros obtenidos", PlatformRestMapper::payments);
    }

    @GetMapping("/accesses")
    public Mono<ResponseEntity<ApiResponse<?>>> accesses(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListPlatformAccessesRequest.newBuilder().setPage(page(shape, page)).setSize(size(shape, size)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListPlatformAccesses", observer -> client.listPlatformAccesses(request, authorization, observer),
            HttpStatus.OK, "Registro obtenido", PlatformRestMapper::accesses);
    }

    /** Completa una respuesta correcta de Company Service con las facturas del mes; un error pasa tal cual. */
    private <T> Mono<ResponseEntity<ApiResponse<?>>> withInvoices(Mono<ResponseEntity<ApiResponse<?>>> call, Class<T> type,
            Function<T, List<Long>> companies, String authorization,
            BiFunction<T, Optional<Map<Long, Integer>>, ?> mapper) {
        return call.flatMap(response -> {
            if (response.getBody() == null || !type.isInstance(response.getBody().data())) {
                return Mono.just(response);
            }
            T data = type.cast(response.getBody().data());
            return issuedInvoices(companies.apply(data), authorization).map(invoices -> ResponseEntity.ok(
                ApiResponse.success(response.getBody().message(), mapper.apply(data, invoices))));
        });
    }

    private Mono<Optional<Map<Long, Integer>>> issuedInvoices(List<Long> companyIds, String authorization) {
        if (companyIds.isEmpty()) {
            return Mono.just(Optional.of(Map.of()));
        }
        var request = CountIssuedInvoicesRequest.newBuilder().addAllCompanyIds(companyIds).build();
        return GatewayGrpcCalls.<CountIssuedInvoicesResponse>unary("CountIssuedInvoices",
                observer -> usage.countIssuedInvoices(request, authorization, observer), HttpStatus.OK, "", r -> r)
            .map(response -> response.getBody() != null
                    && response.getBody().data() instanceof CountIssuedInvoicesResponse counted
                ? Optional.of(counted.getIssuedMap()) : Optional.empty());
    }

    private static int page(RequestShape shape, String value) {
        return shape.intParam("page", value, 0, RequestShape.MAX_PAGE, 0);
    }

    private static int size(RequestShape shape, String value) {
        return shape.intParam("size", value, 1, RequestShape.MAX_SIZE, 0);
    }
}
