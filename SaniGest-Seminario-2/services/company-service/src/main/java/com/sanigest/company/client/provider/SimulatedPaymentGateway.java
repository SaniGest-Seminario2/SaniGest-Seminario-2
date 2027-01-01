package com.sanigest.company.client.provider;

import com.sanigest.company.dtos.result.PaymentResult;
import com.sanigest.company.dtos.result.PaymentResult.SavedCard;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * DEVELOPMENT ONLY: it charges nothing. The "result" is the dummy card chosen on the simulated page. It does not exist
 * with the {@code prod} profile, and only {@code compose.override.yml} (local) and
 * {@code compose.dev.yml} (dev) turn it on.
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
            case APPROVED -> PaymentResult.approved(newReference(idempotencyKey),
                new SavedCard("sim_ok", "Visa", "4242"));
            case RENEWAL_FAILS -> PaymentResult.approved(newReference(idempotencyKey),
                new SavedCard(FAILING_TOKEN, "Mastercard", "0341"));
            case DECLINED -> PaymentResult.declined("Fondos insuficientes");
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "result: simulatedCardUnknown");
        };
    }

    @Override
    public PaymentResult charge(String idempotencyKey, BigDecimal amount, String currency, String cardToken) {
        return FAILING_TOKEN.equals(cardToken)
            ? PaymentResult.declined("Fondos insuficientes")
            : PaymentResult.approved(newReference(idempotencyKey), new SavedCard(cardToken, "Visa", "4242"));
    }

    private static String newReference(String idempotencyKey) {
        return "SIM-" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes(StandardCharsets.UTF_8));
    }
}
