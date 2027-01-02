package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ListAuditLogRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.company.AuditLogEntryBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.AuditLogRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Audit log of the company: who did what, and when. Read only: nothing edits or deletes it. Company Service requires
 * {@code AUDIT_READ} and validates the filters.
 */
@RestController
@RequestMapping("/companies/{companyId}/audit")
public class AuditLogGatewayController {

    private final CompanyServiceClient client;

    public AuditLogGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    /**
     * {@code ?from=2027-01-01&to=2027-01-31&actorUserId=&documentType=SALES_INVOICE&documentId=&action=UPDATED&page=0&size=50}.
     * Newest first, 366 days at most. Without days: the last year, or everything with {@code documentId}, which also requires
     * {@code documentType}.
     */
    @GetMapping
    @ResponseBodyType(value = AuditLogEntryBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", defaultValue = "") String from,
            @RequestParam(value = "to", defaultValue = "") String to,
            @RequestParam(value = "actorUserId", defaultValue = "") String actorUserId,
            @RequestParam(value = "documentType", defaultValue = "") String documentType,
            @RequestParam(value = "documentId", defaultValue = "") String documentId,
            @RequestParam(value = "action", defaultValue = "") String action,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ListAuditLogRequest.newBuilder().setCompanyId(validator.companyId(companyId)).setFrom(from).setTo(to)
            .setActorUserId(actorUserId).setDocumentType(documentType).setDocumentId(documentId).setAction(action)
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListAuditLog", observer -> client.listAuditLog(request, authorization, observer), HttpStatus.OK,
            "Audit log retrieved", AuditLogRestMapper::toPage);
    }
}
