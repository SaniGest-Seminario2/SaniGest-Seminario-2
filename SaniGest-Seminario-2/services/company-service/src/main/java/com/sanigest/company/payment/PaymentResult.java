package com.sanigest.company.payment;

/**
 * Resultado de un cobro.
 *
 * @param reference     identificador del cobro en la pasarela; {@code null} si se rechazó
 * @param card          tarjeta guardada; {@code null} si se rechazó
 * @param declineReason motivo apto para mostrar; {@code null} si se aprobó
 */
public record PaymentResult(boolean approved, String reference, SavedCard card, String declineReason) {

    /** Referencia a la tarjeta en la pasarela. SaniGest nunca recibe ni guarda el número ni el código de seguridad. */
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
