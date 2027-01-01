package com.sanigest.gateway.controllers.platform;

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
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.platform.PlatformBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.platform.PlatformRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
 * Platform panel, only for SaniGest's owners (docs/platform-panel.md). Company Service and Billing Service require the
 * {@code PLATFORM_ADMIN} role and two-step verification, and Company Service records each access. Billing Service counts
 * the invoices issued in the month: if it does not respond, the rest is shown anyway.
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
    @ResponseBodyType(PlatformBodies.Summary.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getSummary(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return unary("GetPlatformSummary",
            observer -> client.getPlatformSummary(GetPlatformSummaryRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Summary retrieved", PlatformRestMapper::toSummary);
    }

    /** Filters: {@code q}, {@code status}, {@code plan} and {@code situation}; the service validates their values. */
    @GetMapping("/companies")
    @ResponseBodyType(value = PlatformBodies.Company.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listCompanies(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", defaultValue = "") String searchText,
            @RequestParam(value = "status", defaultValue = "") String status,
            @RequestParam(value = "plan", defaultValue = "") String plan,
            @RequestParam(value = "situation", defaultValue = "") String situation) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        if (searchText.strip().length() > MAX_QUERY_LENGTH) {
            validator.add("q: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListPlatformCompaniesRequest.newBuilder().setPage(parsePage(validator, page))
            .setSize(parseSize(validator, size))
            .setQuery(searchText.strip()).setStatus(status).setPlan(plan).setSituation(situation).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return withInvoices(GatewayGrpcCalls.<ListPlatformCompaniesResponse>unary("ListPlatformCompanies",
                observer -> client.listPlatformCompanies(request, authorization, observer), HttpStatus.OK,
                "Companies retrieved", response -> response),
            ListPlatformCompaniesResponse.class,
            response -> response.getCompaniesList().stream().map(PlatformCompany::getCompanyId).toList(), authorization,
            PlatformRestMapper::toCompanies);
    }

    /** POST because it leaves a trace: the reason goes in the body, never in the URL. Body: {@code {reason}}. */
    @PostMapping("/companies/{companyId}/open")
    @ResponseBodyType(PlatformBodies.CompanyDetail.class)
    public Mono<ResponseEntity<ApiResponse<?>>> open(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("reason"));
            long id = validator.companyId(companyId);
            String reason = validator.requiredText(json, "reason");
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            var request = OpenPlatformCompanyRequest.newBuilder().setCompanyId(id).setReason(reason).build();
            return withInvoices(GatewayGrpcCalls.<PlatformCompanyDetailResponse>unary("OpenPlatformCompany",
                    observer -> client.openPlatformCompany(request, authorization, observer), HttpStatus.OK,
                    "Company retrieved", response -> response),
                PlatformCompanyDetailResponse.class, response -> List.of(id), authorization,
                PlatformRestMapper::toDetail);
        });
    }

    /** Grants or removes the Pro plan at no cost. Body: {@code {complimentary, reason}}. */
    @PutMapping("/companies/{companyId}/complimentary")
    @ResponseBodyType(PlatformBodies.CompanyDetail.class)
    public Mono<ResponseEntity<ApiResponse<?>>> setComplimentary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "complimentary", RequestValidator::requiredBoolean,
            "SetComplimentaryPlan", "Plan updated", (id, complimentary, reason, observer) -> client.setComplimentaryPlan(
                SetComplimentaryPlanRequest.newBuilder().setCompanyId(id).setComplimentary(complimentary).setReason(reason)
                    .build(), authorization, observer));
    }

    /** Extends the trial to the end of that day. Body: {@code {endsOn, reason}}, with the date YYYY-MM-DD. */
    @PutMapping("/companies/{companyId}/trial")
    @ResponseBodyType(PlatformBodies.CompanyDetail.class)
    public Mono<ResponseEntity<ApiResponse<?>>> extendTrial(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "endsOn", RequestValidator::requiredText,
            "ExtendTrial", "Trial extended", (id, endsOn, reason, observer) -> client.extendTrial(
                ExtendTrialRequest.newBuilder().setCompanyId(id).setEndsOn(endsOn).setReason(reason).build(),
                authorization, observer));
    }

    /** Suspends or reactivates. Body: {@code {suspended, reason}}. */
    @PutMapping("/companies/{companyId}/suspension")
    @ResponseBodyType(PlatformBodies.CompanyDetail.class)
    public Mono<ResponseEntity<ApiResponse<?>>> setSuspended(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return change(companyId, authorization, body, "suspended", RequestValidator::requiredBoolean,
            "SetCompanySuspension", "Company updated", (id, suspended, reason, observer) -> client.setCompanySuspension(
                SetCompanySuspensionRequest.newBuilder().setCompanyId(id).setSuspended(suspended).setReason(reason).build(),
                authorization, observer));
    }

    private interface FieldReader<V> {
        V read(RequestValidator validator, Map<String, Object> json, String field);
    }

    private interface Change<V> {
        void send(long companyId, V value, String reason, StreamObserver<PlatformCompanyDetailResponse> observer);
    }

    /** A change to a company: a value and its reason. It returns the record already changed. */
    private <V> Mono<ResponseEntity<ApiResponse<?>>> change(String companyId, String authorization,
            Mono<Map<String, Object>> body, String field, FieldReader<V> reader, String operation, String message,
            Change<V> change) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of(field, "reason"));
            long id = validator.companyId(companyId);
            V value = reader.read(validator, json, field);
            String reason = validator.requiredText(json, "reason");
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return withInvoices(GatewayGrpcCalls.<PlatformCompanyDetailResponse>unary(operation,
                    observer -> change.send(id, value, reason, observer), HttpStatus.OK, message, response -> response),
                PlatformCompanyDetailResponse.class, response -> List.of(id), authorization,
                PlatformRestMapper::toDetail);
        });
    }

    /** Filter: {@code result} (APPROVED, DECLINED). */
    @GetMapping("/payments")
    @ResponseBodyType(value = PlatformBodies.CompanyPayment.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listPayments(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "result", defaultValue = "") String result) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListPlatformPaymentsRequest.newBuilder().setPage(parsePage(validator, page))
            .setSize(parseSize(validator, size))
            .setResult(result).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPlatformPayments", observer -> client.listPlatformPayments(request, authorization, observer),
            HttpStatus.OK, "Charges retrieved", PlatformRestMapper::toPayments);
    }

    @GetMapping("/accesses")
    @ResponseBodyType(value = PlatformBodies.Access.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listAccesses(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListPlatformAccessesRequest.newBuilder().setPage(parsePage(validator, page))
            .setSize(parseSize(validator, size)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPlatformAccesses", observer -> client.listPlatformAccesses(request, authorization, observer),
            HttpStatus.OK, "Log retrieved", PlatformRestMapper::toAccesses);
    }

    /** Completes a successful Company Service response with the month's invoices; an error passes through as is. */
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
                observer -> usage.countIssuedInvoices(request, authorization, observer), HttpStatus.OK, "",
                response -> response)
            .map(response -> response.getBody() != null
                    && response.getBody().data() instanceof CountIssuedInvoicesResponse counted
                ? Optional.of(counted.getIssuedMap()) : Optional.empty());
    }

    private static int parsePage(RequestValidator validator, String value) {
        return validator.intParam("page", value, 0, RequestValidator.MAX_PAGE, 0);
    }

    private static int parseSize(RequestValidator validator, String value) {
        return validator.intParam("size", value, 1, RequestValidator.MAX_SIZE, 0);
    }
}
