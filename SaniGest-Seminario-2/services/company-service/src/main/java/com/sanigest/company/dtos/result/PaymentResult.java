package com.sanigest.company.dtos.result;

/**
 * Result of a charge.
 *
 * @param reference     the charge's identifier at the gateway; {@code null} if it was declined
 * @param card          saved card; {@code null} if it was declined
 * @param declineReason reason suitable for display; {@code null} if it was approved
 */
public record PaymentResult(boolean approved, String reference, SavedCard card, String declineReason) {

    /** Reference to the card at the gateway. SaniGest never receives or stores the number or the security code. */
    public record SavedCard(String token, String brand, String last4) {
        @Override
        public String toString() {
            return "SavedCard[brand=" + brand + ", last4=" + last4 + "]";
        }
    }

    public static PaymentResult approved(String reference, SavedCard card) {
        return new PaymentResult(true, reference, card, null);
    }

    public static PaymentResult declined(String reason) {
        return new PaymentResult(false, null, null, reason);
    }
}
