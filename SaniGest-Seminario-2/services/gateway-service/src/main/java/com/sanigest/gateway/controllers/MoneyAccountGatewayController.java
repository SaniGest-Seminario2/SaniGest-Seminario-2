package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListMoneyAccountsRequest;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.MovementRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.http.response.ApiResponse;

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
 * API REST de las cuentas de dinero ({@code /companies/{companyId}/money-accounts}): cajas, bancos y tarjetas por
 * liquidar. Billing Service autoriza: {@code FINANCE_READ} para consultar y {@code FINANCE_MANAGE} para crear y editar.
 * Aquí solo se valida la forma. Ver docs/movement-api.md.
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

    /** Todas, activas e inactivas, por nombre. */
    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = ListMoneyAccountsRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListMoneyAccounts", observer -> client.listMoneyAccounts(request, authorization, observer),
            HttpStatus.OK, "Cuentas obtenidas", MovementRestMapper::accounts);
    }

    /** 201 con la cuenta, activa; 409 si el nombre ya existe. */
    @PostMapping
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateMoneyAccountRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setName(required(shape, json, "name")).setType(type(shape, json)).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("CreateMoneyAccount", observer -> client.createMoneyAccount(request, authorization, observer),
                HttpStatus.CREATED, "Cuenta creada correctamente", MovementRestMapper::account);
        });
    }

    /** Reemplaza nombre, tipo y estado. No se borra: {@code active: false} la retira de los movimientos nuevos. */
    @PutMapping("/{accountId}")
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateMoneyAccountRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setAccountId(accountId).setName(required(shape, json, "name")).setType(type(shape, json))
                .setActive(shape.requiredBoolean(json, "active")).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("UpdateMoneyAccount", observer -> client.updateMoneyAccount(request, authorization, observer),
                HttpStatus.OK, "Cuenta actualizada correctamente", MovementRestMapper::account);
        });
    }

    /** Todas las cuentas con sus saldos entre {@code from} y {@code to}, ambos opcionales e incluidos. */
    @GetMapping("/balances")
    public Mono<ResponseEntity<ApiResponse<?>>> balances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = ListAccountBalancesRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setFrom(from == null ? "" : from.strip()).setTo(to == null ? "" : to.strip()).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListAccountBalances", observer -> client.listAccountBalances(request, authorization, observer),
            HttpStatus.OK, "Saldos obtenidos", MovementRestMapper::balances);
    }

    /** Fija o corrige el saldo de partida. Repetirla da el mismo resultado. */
    @PutMapping("/{accountId}/starting-balance")
    public Mono<ResponseEntity<ApiResponse<?>>> startWith(@PathVariable("companyId") String companyId,
            @PathVariable("accountId") String accountId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, STARTING_BALANCE_PROPERTIES);
            var request = SetStartingBalanceRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setAccountId(accountId).setAmount(required(shape, json, "amount"))
                .setDate(required(shape, json, "date")).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("SetStartingBalance", observer -> client.setStartingBalance(request, authorization, observer),
                HttpStatus.OK, "Saldo de partida guardado", MovementRestMapper::balance);
        });
    }

    private static MoneyAccountType type(RequestShape shape, Map<String, Object> json) {
        return shape.enumParam("type", required(shape, json, "type"), MovementRestMapper::parseAccountType,
            MoneyAccountType.MONEY_ACCOUNT_TYPE_UNSPECIFIED, MovementRestMapper.ACCOUNT_TYPES);
    }

    private static String required(RequestShape shape, Map<String, Object> json, String field) {
        String value = shape.requiredText(json, field);
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
