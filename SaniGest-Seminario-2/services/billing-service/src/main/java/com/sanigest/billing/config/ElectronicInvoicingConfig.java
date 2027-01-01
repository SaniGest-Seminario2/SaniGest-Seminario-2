package com.sanigest.billing.config;

import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.client.provider.SimulatedElectronicInvoiceProvider;
import com.sanigest.billing.repository.ElectronicSimulationRepository;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Electronic invoicing provider ({@code billing.electronic.provider}): {@code none} (unavailable, everything is issued
 * with a traditional NCF) or {@code simulated} (development). An unknown value prevents startup.
 */
@Configuration(proxyBeanMethods = false)
public class ElectronicInvoicingConfig {

    @Bean
    ElectronicInvoicing electronicInvoicing(@Value("${billing.electronic.provider:none}") String provider,
            ElectronicSimulationRepository simulation, Clock clock) {
        return switch (provider) {
            case "none" -> new ElectronicInvoicing(null);
            case "simulated" -> new ElectronicInvoicing(new SimulatedElectronicInvoiceProvider(simulation::get, clock));
            default -> throw new IllegalStateException("Unknown billing.electronic.provider: " + provider);
        };
    }
}
