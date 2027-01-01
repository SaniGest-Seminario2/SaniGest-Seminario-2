package com.sanigest.company.policy;

import static com.sanigest.company.policy.CompanyTaxIdPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.type.CompanyType;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class CompanyTaxIdPolicyTest {

    private static final String RNC = "401007551";
    private static final String CEDULA = "00113918205";

    @Test
    void legalEntityOnlyAcceptsRnc() {
        assertEquals(Optional.empty(), findViolation(CompanyType.PERSONA_JURIDICA, RNC));
        assertEquals(Optional.of(INVALID_RNC), findViolation(CompanyType.PERSONA_JURIDICA, CEDULA));
    }

    @Test
    void individualAcceptsCedulaOrRnc() {
        assertEquals(Optional.empty(), findViolation(CompanyType.PERSONA_FISICA, CEDULA));
        assertEquals(Optional.empty(), findViolation(CompanyType.PERSONA_FISICA, RNC));
    }

    @Test
    void rejectsWrongCheckDigit() {
        assertEquals(Optional.of(INVALID_RNC), findViolation(CompanyType.PERSONA_JURIDICA, "111111111"));
        assertEquals(Optional.of(INVALID_TAX_ID), findViolation(CompanyType.PERSONA_FISICA, "00113918206"));
    }

    @Test
    void missingDocumentIsReportedByTheDto() {
        assertEquals(Optional.empty(), findViolation(CompanyType.PERSONA_JURIDICA, null));
    }
}
