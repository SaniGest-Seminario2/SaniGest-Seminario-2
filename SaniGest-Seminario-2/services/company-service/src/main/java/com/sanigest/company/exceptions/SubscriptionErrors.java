package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the subscription: a single text per situation, for whoever raises or maps them. */
public final class SubscriptionErrors {

    public static final String SEATS_FULL = "seatsFull(max=%d)";
    public static final String NO_GATEWAY = "Card payments are not available";
    public static final String ALREADY_ACTIVE = "The company already has an active subscription";
    public static final String NOT_RENEWABLE = "The subscription is not active";
    public static final String CHECKOUT_EXPIRED = "checkoutId: checkoutExpired";
    public static final String ASSISTANT_EXHAUSTED = "assistantExhausted(max=%d)";
    public static final String ASSISTANT_READ_ONLY = "assistantReadOnly";
    public static final String SUSPENDED = "SaniGest suspended this company";
    public static final String MESSAGE_LENGTH = "message: supportMessageLength(min=10|max=1000)";
    public static final String SUPPORT_COOLDOWN = "supportCooldown";

    private SubscriptionErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, "Subscription not found");
    }
}
