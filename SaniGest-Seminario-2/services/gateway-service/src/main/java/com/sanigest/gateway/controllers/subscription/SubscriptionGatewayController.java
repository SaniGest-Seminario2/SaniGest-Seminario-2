package com.sanigest.gateway.controllers.subscription;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ConfirmSubscriptionCheckoutRequest;
import com.sanigest.contract.company.v1.ContactSupportRequest;
import com.sanigest.contract.company.v1.ContactSupportResponse;
import com.sanigest.contract.company.v1.GetSubscriptionRequest;
import com.sanigest.contract.company.v1.StartSubscriptionCheckoutRequest;
import com.sanigest.contract.company.v1.UpdateSubscriptionRenewalRequest;
import com.sanigest.gateway.dtos.subscription.SubscriptionBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
    @ResponseBodyType(SubscriptionBodies.Subscription.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetSubscriptionRequest.newBuilder().setCompanyId(id).build();
        return unary("GetSubscription", observer -> client.getSubscription(request, authorization, observer),
            HttpStatus.OK, "Subscription retrieved", SubscriptionRestMapper::toSubscription);
    }

    /** Body: {@code {plan}}. */
    @PostMapping("/checkouts")
    @ResponseBodyType(SubscriptionBodies.Checkout.class)
    public Mono<ResponseEntity<ApiResponse<?>>> startCheckout(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("plan"), (validator, json) -> {
            String plan = validator.requiredText(json, "plan");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = StartSubscriptionCheckoutRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setPlan(plan).build();
            return unary("StartSubscriptionCheckout",
                observer -> client.startSubscriptionCheckout(request, authorization, observer), HttpStatus.CREATED,
                "Payment started", SubscriptionRestMapper::toCheckout);
        });
    }

    /** Body: {@code {result}}. A declined payment is 200 with {@code approved: false}. */
    @PostMapping("/checkouts/{checkoutId}/confirm")
    @ResponseBodyType(SubscriptionBodies.Confirmation.class)
    public Mono<ResponseEntity<ApiResponse<?>>> confirmCheckout(@PathVariable("companyId") String companyId,
            @PathVariable("checkoutId") String checkoutId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("result"), (validator, json) -> {
            String checkout = validator.requireUuid("checkoutId", checkoutId);
            String result = validator.requiredText(json, "result");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = ConfirmSubscriptionCheckoutRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setCheckoutId(checkout).setPaymentResult(result).build();
            return unary("ConfirmSubscriptionCheckout",
                observer -> client.confirmSubscriptionCheckout(request, authorization, observer), HttpStatus.OK,
                "Payment processed", SubscriptionRestMapper::toConfirmation);
        });
    }

    /** Body: {@code {autoRenew, plan}}. */
    @PutMapping("/renewal")
    @ResponseBodyType(SubscriptionBodies.Subscription.class)
    public Mono<ResponseEntity<ApiResponse<?>>> updateRenewal(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("autoRenew", "plan"), (validator, json) -> {
            boolean autoRenew = validator.requiredBoolean(json, "autoRenew");
            String plan = validator.requiredText(json, "plan");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = UpdateSubscriptionRenewalRequest.newBuilder().setCompanyId(Long.parseLong(companyId))
                .setAutoRenew(autoRenew).setPlan(plan).build();
            return unary("UpdateSubscriptionRenewal",
                observer -> client.updateSubscriptionRenewal(request, authorization, observer), HttpStatus.OK,
                "Renewal updated", SubscriptionRestMapper::toSubscription);
        });
    }

    /** Message to SaniGest, which receives it by email. Body: {@code {message}}. */
    @PostMapping("/support")
    @ResponseBodyType(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> contactSupport(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(companyId, authorization, body, Set.of("message"), (validator, json) -> {
            String message = validator.requiredText(json, "message");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = ContactSupportRequest.newBuilder().setCompanyId(Long.parseLong(companyId)).setMessage(message).build();
            return unary("ContactSupport", observer -> client.contactSupport(request, authorization, observer),
                HttpStatus.ACCEPTED, "Message sent", (ContactSupportResponse response) -> null);
        });
    }

    private static Mono<ResponseEntity<ApiResponse<?>>> write(String companyId, String authorization,
            Mono<Map<String, Object>> body, Set<String> allowed,
            BiFunction<RequestValidator, Map<String, Object>, Mono<ResponseEntity<ApiResponse<?>>>> handler) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.companyId(companyId);
            validator.onlyAllowed(json, allowed);
            return handler.apply(validator, json);
        });
    }
}
