package com.sanigest.purchasing.config;

import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.client.provider.SimulatedReceivedInvoiceProvider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@code purchasing.electronic.provider}: {@code none} or {@code simulated} (development). Another value prevents startup. */
@Configuration(proxyBeanMethods = false)
public class ElectronicReceptionConfig {

    @Bean
    ElectronicReception electronicReception(@Value("${purchasing.electronic.provider:none}") String provider) {
        return switch (provider) {
            case "none" -> new ElectronicReception(null);
            case "simulated" -> new ElectronicReception(new SimulatedReceivedInvoiceProvider());
            default -> throw new IllegalStateException("Unknown purchasing.electronic.provider: " + provider);
        };
    }
}
