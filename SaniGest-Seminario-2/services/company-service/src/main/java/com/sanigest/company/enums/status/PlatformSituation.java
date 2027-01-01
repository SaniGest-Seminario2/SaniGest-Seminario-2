package com.sanigest.company.enums.status;

/** Subscriptions worth reviewing in the platform panel. */
public enum PlatformSituation {
    /** The trial ends in the coming days. */
    TRIAL_ENDING,
    /** The card was declined on renewal and it is still unpaid. */
    RENEWAL_FAILED,
    /** It turned off renewal, even if the paid period has not ended. */
    CANCELLATION,
    /** It uses Pro at no cost, granted by SaniGest. */
    COMPLIMENTARY
}
