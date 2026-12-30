package com.sanigest.company.dtos;

/** @param declineReason {@code null} if it was approved */
public record CheckoutResult(boolean approved, String declineReason, SubscriptionView subscription) {}
