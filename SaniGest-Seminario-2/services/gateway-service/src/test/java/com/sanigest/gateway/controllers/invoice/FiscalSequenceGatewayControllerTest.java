package com.sanigest.gateway.controllers.invoice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.contract.billing.v1.FiscalSequence;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.contract.billing.v1.VoidedFiscalRange;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.billing.InvoiceServiceClient;

import io.grpc.stub.StreamObserver;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class FiscalSequenceGatewayControllerTest {

    private static final String TOKEN = "Bearer t";
    private final InvoiceServiceClient client = mock(InvoiceServiceClient.class);
    private final WebTestClient webClient = WebTestClient.bindToController(new FiscalSequenceGatewayController(client))
        .webFilter(new ContractCheck()).build();

    @Test
    void setsTheRangeOfASeries() {
        var sent = new AtomicReference<SetFiscalSequenceRequest>();
        doAnswer(call -> {
            sent.set(call.getArgument(0));
            StreamObserver<FiscalSequencesResponse> observer = call.getArgument(2);
            observer.onNext(FiscalSequencesResponse.newBuilder().setElectronicAvailable(true)
                .addSequences(FiscalSequence.newBuilder().setSeries("B01").setNext(3))
                .addSequences(FiscalSequence.newBuilder().setSeries("E31").setNext(1).setRangeEnd(500)
                    .setExpiresOn("2027-12-31")).build());
            observer.onCompleted();
            return null;
        }).when(client).setFiscalSequence(any(), eq(TOKEN), any());

        webClient.put().uri("/companies/10/fiscal-sequences/E31").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("from", 1, "to", 500, "expiresOn", "2027-12-31")).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.sequences[0].rangeEnd").isEmpty()
            .jsonPath("$.data.sequences[1].rangeEnd").isEqualTo(500)
            .jsonPath("$.data.electronicAvailable").isEqualTo(true)
            .jsonPath("$.data.simulatedResult").isEmpty();
        assertEquals("E31", sent.get().getSeries());
        assertEquals(500, sent.get().getTo());
    }

    @Test
    void voidsUnusedNumbers() {
        var sent = new AtomicReference<VoidFiscalRangeRequest>();
        doAnswer(call -> {
            sent.set(call.getArgument(0));
            StreamObserver<FiscalSequencesResponse> observer = call.getArgument(2);
            observer.onNext(FiscalSequencesResponse.newBuilder()
                .addVoids(VoidedFiscalRange.newBuilder().setId("v1").setSeries("E31").setFrom(41).setTo(50)
                    .setStatus(ElectronicInvoiceStatus.ELECTRONIC_INVOICE_STATUS_PENDING))
                .addVoids(VoidedFiscalRange.newBuilder().setId("v2").setSeries("B01")
                    .setDgiiType("01")).build());
            observer.onCompleted();
            return null;
        }).when(client).voidFiscalRange(any(), eq(TOKEN), any());

        webClient.post().uri("/companies/10/fiscal-sequences/E31/voids").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("from", 41, "to", 50, "reason", "No se usarán")).exchange()
            .expectStatus().isCreated().expectBody()
            .jsonPath("$.data.voids[0].status").isEqualTo("PENDING")
            .jsonPath("$.data.voids[0].dgiiType").isEmpty()
            .jsonPath("$.data.voids[1].dgiiType").isEqualTo("01")
            .jsonPath("$.data.voids[1].status").isEmpty();
        assertEquals(41, sent.get().getFrom());
        assertEquals("No se usarán", sent.get().getReason());
        assertEquals("", sent.get().getDgiiType());

        webClient.post().uri("/companies/10/fiscal-sequences/B01/voids").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("from", 41, "to", 50, "reason", "Talonario perdido", "dgiiType", "10")).exchange()
            .expectStatus().isCreated();
        assertEquals("10", sent.get().getDgiiType());

        webClient.post().uri("/companies/10/fiscal-sequences/E31/voids").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("from", 41, "to", 50)).exchange()
            .expectStatus().isBadRequest();
    }

    @Test
    void rejectsAnIncompleteBodyAndRequiresASession() {
        webClient.put().uri("/companies/10/fiscal-sequences/E31").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("from", 1)).exchange().expectStatus().isBadRequest();
        webClient.get().uri("/companies/10/fiscal-sequences").exchange().expectStatus().isUnauthorized();
        verifyNoInteractions(client);
    }
}
