package com.sanigest.security.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Matriz llamador → métodos: deniega por defecto y rechaza configuraciones ambiguas. */
class ServiceAuthenticationPropertiesTest {

    private static final ServiceAuthenticationProperties.Caller GATEWAY = new ServiceAuthenticationProperties.Caller(
        "sanigest-gateway-service", List.of("sanigest.company.v1.CompanyService/*"));

    @Test
    void wildcardCoversOnlyTheNamedService() {
        var matrix = new ServiceAuthenticationProperties("sanigest-company-service", "sanigest.company.delegated",
            List.of(GATEWAY));

        assertTrue(matrix.allows("sanigest-gateway-service", "sanigest.company.v1.CompanyService/AcceptInvitation"));
        assertFalse(matrix.allows("sanigest-gateway-service", "sanigest.company.v1.CompanyServiceAdmin/Delete"));
        assertFalse(matrix.allows("sanigest-gateway-service", "sanigest.user.v1.UserService/GetCurrentUser"));
        assertFalse(matrix.allows("sanigest-company-service", "sanigest.company.v1.CompanyService/GetCompany"));
        assertFalse(matrix.allows(null, "sanigest.company.v1.CompanyService/GetCompany"));
    }

    @Test
    void invalidConfigurationsDoNotStart() {
        assertThrows(IllegalArgumentException.class,
            () -> new ServiceAuthenticationProperties(" ", "scope", List.of(GATEWAY)));
        assertThrows(IllegalArgumentException.class,
            () -> new ServiceAuthenticationProperties("aud", "", List.of(GATEWAY)));
        assertThrows(IllegalArgumentException.class, () -> new ServiceAuthenticationProperties("aud", "scope", List.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new ServiceAuthenticationProperties("aud", "scope", List.of(GATEWAY, GATEWAY)));
        assertThrows(IllegalArgumentException.class,
            () -> new ServiceAuthenticationProperties.Caller("c", List.of("SinBarra")));
        assertThrows(IllegalArgumentException.class, () -> new ServiceAuthenticationProperties.Caller("c", List.of()));
    }
}
