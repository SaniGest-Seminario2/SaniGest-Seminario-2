package com.sanigest.company.payment;

import java.math.BigDecimal;

/**
 * Pasarela de pago con tarjeta. Se invoca siempre fuera de una transacción de base de datos.
 * <p>
 * {@code idempotencyKey} identifica el cobro: repetir una llamada ya aprobada con la misma clave debe devolver la misma
 * {@code reference} sin cobrar otra vez. Un rechazo es un resultado; una excepción significa "no se sabe".
 */
public interface PaymentGateway {

    /** Nombre para que el frontend sepa qué página de pago abrir. */
    String provider();

    /** Confirma el pago que el cliente hizo en la página de la pasarela y guarda la tarjeta para renovar. */
    PaymentResult confirm(String idempotencyKey, BigDecimal amount, String currency, String paymentResult);

    /** Cobra una renovación con la tarjeta guardada. */
    PaymentResult charge(String idempotencyKey, BigDecimal amount, String currency, String cardToken);
}
