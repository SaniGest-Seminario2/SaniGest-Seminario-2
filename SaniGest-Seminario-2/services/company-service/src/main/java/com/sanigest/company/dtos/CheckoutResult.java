package com.sanigest.company.dtos;

/** @param declineReason {@code null} si se aprobó */
public record CheckoutResult(boolean approved, String declineReason, SubscriptionView subscription) {}
