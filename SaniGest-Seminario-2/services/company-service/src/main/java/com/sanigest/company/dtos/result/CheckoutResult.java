package com.sanigest.company.dtos.result;

import com.sanigest.company.dtos.view.SubscriptionView;

/** @param declineReason {@code null} if it was approved */
public record CheckoutResult(boolean approved, String declineReason, SubscriptionView subscription) {}
