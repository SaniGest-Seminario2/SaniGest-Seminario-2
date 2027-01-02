package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.view.FiscalSequence;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.SimulatedResult;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.repository.ElectronicSimulationRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.support.Invoices;
import com.sanigest.billing.worker.VoidedRangeSender;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Voiding of unused numbers with a real PostgreSQL and the simulated DGII. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class VoidedRangeIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private VoidedRangeService service;
    @Autowired private VoidedRangeSender sender;
    @Autowired private NcfSequence sequences;
    @Autowired private ElectronicSimulationRepository simulation;
    @Autowired private InvoiceService invoices;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        jdbc.update("DELETE FROM invoice_payments");
        repository.deleteAll();
        for (var table : List.of("invoice_sequences", "ncf_sequences", "ncf_voids", "electronic_simulations", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
    }

    private VoidedRange voidRange(String series, long from, long to) {
        boolean electronic = series.startsWith("E");
        return service.create(10, series, from, to, "Talonario dañado", electronic ? null : VoidType.DAMAGED_PREPRINTED,
            electronic ? "131000009" : null, ACTOR, "Ana");
    }

    private String rejected(String series, long from, long to) {
        var exception = assertThrows(ServiceException.class, () -> voidRange(series, from, to));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        return exception.getMessage();
    }

    private FiscalSequence b02() {
        return sequences.list(10).get(1);
    }

    private String issue() {
        return invoices.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID()), WITH_TAX_ID, ITEMS,
            ACTOR).getNcf();
    }

    private VoidedRange only() {
        return service.list(10).getFirst();
    }

    @Test
    void voidedNumbersAreNeverIssuedNorLoadedAgain() {
        jdbc.update("DELETE FROM ncf_sequences WHERE company_id = 10");
        assertEquals("from: rangeMissing", rejected("B02", 1, 5));
        sequences.setRange(10, "B02", 1, 100, null);
        assertEquals("B0200000001", issue());

        assertTrue(rejected("B02", 1, 5).contains("rangeOutside(from=2|to=100)"));
        assertTrue(rejected("B02", 90, 101).contains("rangeOutside(from=2|to=100)"));
        assertTrue(rejected("B02", 10, 20).contains("rangeNotAtAnEnd(next=2|"));

        var head = voidRange("B02", 2, 10);
        assertNull(head.getStatus(), "a traditional series is not sent");
        assertEquals("B0200000011", issue());
        voidRange("B02", 91, 100);
        assertEquals(new FiscalSequence("B02", 12, 90L, null), b02());

        var again = assertThrows(ServiceException.class, () -> sequences.setRange(10, "B02", 12, 95, null));
        assertEquals("from: rangeVoided(from=91|to=100)", again.getMessage());
        assertEquals(new FiscalSequence("B02", 12, 90L, null), b02());
        sequences.setRange(10, "B02", 101, 200, null);
        assertEquals("B0200000101", issue());
        assertEquals(2, service.list(10).size());
        assertTrue(service.list(11).isEmpty());
    }

    @Test
    void voidingTheWholeRestExhaustsTheRange() {
        sequences.setRange(10, "B02", 5, 9, null);
        voidRange("B02", 5, 9);
        assertTrue(assertThrows(ServiceException.class, this::issue).getMessage().contains("sequenceExhausted"));
        assertTrue(rejected("B02", 10, 10).contains("rangeNothingLeft"));
    }

    @Test
    void anElectronicRangeIsReportedAndARejectedOneCanBeResent() {
        sequences.setRange(10, "E31", 1, 50, null);
        simulation.set(10, SimulatedResult.UNAVAILABLE);
        voidRange("E31", 41, 50);
        sender.sendDue();
        assertEquals(ElectronicStatus.PENDING, only().getStatus());
        assertEquals(ElectronicInvoiceService.NOT_RESPONDING, only().getMessage());

        simulation.set(10, SimulatedResult.REJECTED);
        jdbc.update("UPDATE ncf_voids SET next_attempt_at = now() - interval '1 minute'");
        sender.sendDue();
        assertEquals(ElectronicStatus.REJECTED, only().getStatus());
        assertNull(only().getNextAttemptAt());

        simulation.set(10, SimulatedResult.ACCEPTED);
        assertThrows(ServiceException.class, () -> service.resend(11, only().getId()));
        service.resend(10, only().getId());
        sender.sendDue();
        assertEquals(ElectronicStatus.ACCEPTED, only().getStatus());
        assertNull(only().getMessage());
        assertThrows(ServiceException.class, () -> service.resend(10, only().getId()));
    }
}
