package com.sanigest.company.payment;

import com.sanigest.company.payment.PaymentResult.SavedCard;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * SOLO DESARROLLO: no cobra nada. El "resultado" es la tarjeta ficticia elegida en la página simulada. No existe con el
 * perfil {@code prod}, y solo la activan {@code compose.override.yml} (local) y
 * {@code compose.dev.yml} (dev).
 */
@Component
@Profile("!prod")
@ConditionalOnProperty(prefix = "company.subscription", name = "gateway", havingValue = "simulated")
public class SimulatedPaymentGateway implements PaymentGateway {

    static final String APPROVED = "APPROVED";
    static final String DECLINED = "DECLINED";
    static final String RENEWAL_FAILS = "RENEWAL_FAILS";
    private static final String FAILING_TOKEN = "sim_renewal_fails";

    @Override
    public String provider() {
        return "SIMULATED";
    }

    @Override
    public PaymentResult confirm(String idempotencyKey, BigDecimal amount, String currency, String paymentResult) {
        return switch (paymentResult) {
            case APPROVED -> PaymentResult.approved(reference(idempotencyKey), new SavedCard("sim_ok", "Visa", "4242"));
            case RENEWAL_FAILS -> PaymentResult.approved(reference(idempotencyKey),
                new SavedCard(FAILING_TOKEN, "Mastercard", "0341"));
            case DECLINED -> PaymentResult.declined("Fondos insuficientes");
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "result: Tarjeta simulada desconocida");
        };
    }

    @Override
    public PaymentResult charge(String idempotencyKey, BigDecimal amount, String currency, String cardToken) {
        return FAILING_TOKEN.equals(cardToken)
            ? PaymentResult.declined("Fondos insuficientes")
            : PaymentResult.approved(reference(idempotencyKey), new SavedCard(cardToken, "Visa", "4242"));
    }

    private static String reference(String idempotencyKey) {
        return "SIM-" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes(StandardCharsets.UTF_8));
    }
}
