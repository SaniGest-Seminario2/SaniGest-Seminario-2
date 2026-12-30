package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ConfirmSubscriptionCheckoutRequest;
import com.sanigest.contract.company.v1.ContactSupportRequest;
import com.sanigest.contract.company.v1.ContactSupportResponse;
import com.sanigest.contract.company.v1.GetSubscriptionRequest;
import com.sanigest.contract.company.v1.StartSubscriptionCheckoutRequest;
import com.sanigest.contract.company.v1.UpdateSubscriptionRenewalRequest;
import com.sanigest.gateway.dtos.SubscriptionBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.SubscriptionRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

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
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * The company's subscription to SaniGest (docs/subscriptions.md). Company Service authorizes:
 * {@code SUBSCRIPTION_READ} to query and {@code SUBSCRIPTION_MANAGE} (owner only) to pay or change the renewal. No
 * body accepts card data.
 */
@RestController
@RequestMapping("/companies/{companyId}/subscription")
public class SubscriptionGatewayController {

    private final CompanyServiceClient client;

    public SubscriptionGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @Returns(SubscriptionBodies.Subscription.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long id = shape.companyId(companyId);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetSubscriptionRequest.newBuilder().setCompanyId(id).build();
        return unary("GetSubscription", observer -> client.getSubscription(request, authorization, observer),
            HttpStatus.OK, "Suscripción obtenida", SubscriptionRestMapper::subscription);
    }

    /** Body: {@code {plan}}. */
    @PostMapping("/checkouts")
    @Returns(SubscriptionBodies.Checkout.class)
    public Mono<ResponseEntity<ApiResponse<?>>> startCheckout(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("plan"), (shape, json) -> {
            String plan = shape.requiredText(json, "plan");
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var request = StartSubscriptionCheckoutRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setPlan(plan).build();
            return unary("StartSubscriptionCheckout",
                observer -> client.startSubscriptionCheckout(request, authorization, observer), HttpStatus.CREATED,
                "Pago iniciado", SubscriptionRestMapper::checkout);
        });
    }

    /** Body: {@code {result}}. A declined payment is 200 with {@code approved: false}. */
    @PostMapping("/checkouts/{checkoutId}/confirm")
    @Returns(SubscriptionBodies.Confirmation.class)
    public Mono<ResponseEntity<ApiResponse<?>>> confirmCheckout(@PathVariable("companyId") String companyId,
            @PathVariable("checkoutId") String checkoutId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("result"), (shape, json) -> {
            String checkout = shape.uuid("checkoutId", checkoutId);
            String result = shape.requiredText(json, "result");
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var request = ConfirmSubscriptionCheckoutRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setCheckoutId(checkout).setPaymentResult(result).build();
            return unary("ConfirmSubscriptionCheckout",
                observer -> client.confirmSubscriptionCheckout(request, authorization, observer), HttpStatus.OK,
                "Pago procesado", SubscriptionRestMapper::confirmation);
        });
    }

    /** Body: {@code {autoRenew, plan}}. */
    @PutMapping("/renewal")
    @Returns(SubscriptionBodies.Subscription.class)
    public Mono<ResponseEntity<ApiResponse<?>>> updateRenewal(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("autoRenew", "plan"), (shape, json) -> {
            boolean autoRenew = shape.requiredBoolean(json, "autoRenew");
            String plan = shape.requiredText(json, "plan");
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var request = UpdateSubscriptionRenewalRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setAutoRenew(autoRenew).setPlan(plan).build();
            return unary("UpdateSubscriptionRenewal",
                observer -> client.updateSubscriptionRenewal(request, authorization, observer), HttpStatus.OK,
                "Renovación actualizada", SubscriptionRestMapper::subscription);
        });
    }

    /** Message to SaniGest, which receives it by email. Body: {@code {message}}. */
    @PostMapping("/support")
    @Returns(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> contactSupport(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("message"), (shape, json) -> {
            String message = shape.requiredText(json, "message");
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var request = ContactSupportRequest.newBuilder().setCompanyId(Long.parseLong(companyId)).setMessage(message).build();
            return unary("ContactSupport", observer -> client.contactSupport(request, authorization, observer),
                HttpStatus.ACCEPTED, "Mensaje enviado", (ContactSupportResponse r) -> null);
        });
    }

    private static Mono<ResponseEntity<ApiResponse<?>>> write(String companyId, String authorization,
            Mono<Map<String, Object>> body, Set<String> allowed,
            BiFunction<RequestShape, Map<String, Object>, Mono<ResponseEntity<ApiResponse<?>>>> handler) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.companyId(companyId);
            shape.onlyAllowed(json, allowed);
            return handler.apply(shape, json);
        });
    }
}
