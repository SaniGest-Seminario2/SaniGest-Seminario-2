package com.sanigest.company.mappers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.company.dtos.view.AuditLogEntry.Change;

import java.util.List;

import org.junit.jupiter.api.Test;

class AuditDetailsMapperTest {

    @Test
    void turnsTheDetailsIntoChangesWithoutTheInternalOnes() {
        assertEquals(List.of(new Change("role", "CASHIER", "BILLER")),
            AuditDetailsMapper.toChanges("fromRole=CASHIER,toRole=BILLER"));
        assertEquals(List.of(new Change("role", null, "ADMIN")), AuditDetailsMapper.toChanges("role=ADMIN,eventId=abc"));
        assertEquals(List.of(new Change("autoRenew", null, "false"), new Change("nextPlan", null, null)),
            AuditDetailsMapper.toChanges("autoRenew=false,nextPlan=null"));
        assertEquals(List.of(), AuditDetailsMapper.toChanges("version=3"));
        assertEquals(List.of(), AuditDetailsMapper.toChanges(null));
    }
}
