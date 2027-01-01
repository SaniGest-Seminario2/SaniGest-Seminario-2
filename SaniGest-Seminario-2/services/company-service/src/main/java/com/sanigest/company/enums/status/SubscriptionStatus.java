package com.sanigest.company.enums.status;

/** Status of a subscription at an instant. It is not persisted: {@code CompanySubscription.status} calculates it. */
public enum SubscriptionStatus {
    TRIAL,
    ACTIVE,
    /** It expired without payment; during the grace period everything keeps working. */
    PAST_DUE,
    READ_ONLY,
    /** The owner canceled the renewal and the paid period ended. */
    CANCELED,
    /** SaniGest suspended it: paying does not fix it. */
    SUSPENDED;

    public boolean blocksWrites() {
        return this == READ_ONLY || this == CANCELED || this == SUSPENDED;
    }
}
