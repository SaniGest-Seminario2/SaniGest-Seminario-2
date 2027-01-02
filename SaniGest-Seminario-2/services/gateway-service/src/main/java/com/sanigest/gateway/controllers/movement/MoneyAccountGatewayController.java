package com.sanigest.gateway.controllers.movement;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListMoneyAccountsRequest;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.gateway.dtos.movement.AccountBalanceBody;
import com.sanigest.gateway.dtos.movement.MoneyAccountBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.movement.MovementRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * REST API of the money accounts ({@code /companies/{companyId}/money-accounts}): cash, banks and cards to be settled.
 * Billing Service authorizes: {@code FINANCE_READ} to query and {@code FINANCE_MANAGE} to create and edit.
 * Only the form is validated here.
 */
@RestController
@RequestMapping("/companies/{companyId}/money-accounts")
public class MoneyAccountGatewayController {

    static final Set<String> CREATE_PROPERTIES = Set.of("name", "type");
    static final Set<String> UPDATE_PROPERTIES = Set.of("name", "type", "active");
    static final Set<String> STARTING_BALANCE_PROPERTIES = Set.of("amount", "date");

    private final MovementServiceClient client;

    public MoneyAccountGatewayController(MovementServiceClient client) {
        this.client = client;
    }

    /** All of them, active and inactive: first the initial ones without a name of their own, then by name. */
    @GetMapping
    @ResponseBodyType(value = MoneyAccountBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ListMoneyAccountsRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListMoneyAccounts", observer -> client.listMoneyAccounts(request, authorization, observer),
            HttpStatus.OK, "Accounts retrieved", MovementRestMapper::toAccounts);
    }

    /** 201 with the account, active; 409 if the name already exists. */
    @PostMapping
    @ResponseBodyType(MoneyAccountBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateMoneyAccountRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setName(requireText(validator, json, "name")).setType(parseType(validator, json)).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("CreateMoneyAccount", observer -> client.createMoneyAccount(request, authorization, observer),
                HttpStatus.CREATED, "Account created", MovementRestMapper::toAccount);
        });
    }

    /** Replaces name, type and status. An initial account without a name goes back to the system's, which is translated. It is not deleted: {@code active: false} withdraws it from new movements. */
    @PutMapping("/{accountId}")
    @ResponseBodyType(MoneyAccountBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateMoneyAccountRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setAccountId(accountId).setName(validator.optionalText(json, "name"))
                .setType(parseType(validator, json))
                .setActive(validator.requiredBoolean(json, "active")).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("UpdateMoneyAccount", observer -> client.updateMoneyAccount(request, authorization, observer),
                HttpStatus.OK, "Account updated", MovementRestMapper::toAccount);
        });
    }

    /** All the accounts with their balances between {@code from} and {@code to}, both optional and inclusive. */
    @GetMapping("/balances")
    @ResponseBodyType(value = AccountBalanceBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ListAccountBalancesRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setFrom(from == null ? "" : from.strip()).setTo(to == null ? "" : to.strip()).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListAccountBalances", observer -> client.listAccountBalances(request, authorization, observer),
            HttpStatus.OK, "Balances retrieved", MovementRestMapper::toBalances);
    }

    /** Sets or corrects the opening balance. Repeating it gives the same result. */
    @PutMapping("/{accountId}/starting-balance")
    @ResponseBodyType(AccountBalanceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> startWith(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, STARTING_BALANCE_PROPERTIES);
            var request = SetStartingBalanceRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setAccountId(accountId).setAmount(requireText(validator, json, "amount"))
                .setDate(requireText(validator, json, "date")).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("SetStartingBalance", observer -> client.setStartingBalance(request, authorization, observer),
                HttpStatus.OK, "Starting balance saved", MovementRestMapper::toBalance);
        });
    }

    private static MoneyAccountType parseType(RequestValidator validator, Map<String, Object> json) {
        return validator.enumParam("type", requireText(validator, json, "type"), MovementRestMapper::parseAccountType,
            MoneyAccountType.MONEY_ACCOUNT_TYPE_UNSPECIFIED, MovementRestMapper.ACCOUNT_TYPES);
    }

    private static String requireText(RequestValidator validator, Map<String, Object> json, String field) {
        String value = validator.requiredText(json, field);
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
