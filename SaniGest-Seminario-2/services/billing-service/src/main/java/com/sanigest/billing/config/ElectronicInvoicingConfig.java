package com.sanigest.billing.config;

import com.sanigest.billing.client.SimulatedElectronicInvoiceProvider;
import com.sanigest.billing.repository.ElectronicSimulation;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Proveedor de facturación electrónica ({@code billing.electronic.provider}): {@code none} (no disponible, todo se emite
 * con NCF tradicional) o {@code simulated} (desarrollo). Un valor desconocido impide arrancar.
 */
@Configuration(proxyBeanMethods = false)
public class ElectronicInvoicingConfig {

    @Bean
    ElectronicInvoicing electronicInvoicing(@Value("${billing.electronic.provider:none}") String provider,
            ElectronicSimulation simulation, Clock clock) {
        return switch (provider) {
            case "none" -> new ElectronicInvoicing(null);
            case "simulated" -> new ElectronicInvoicing(new SimulatedElectronicInvoiceProvider(simulation, clock));
            default -> throw new IllegalStateException("billing.electronic.provider desconocido: " + provider);
        };
    }
}
