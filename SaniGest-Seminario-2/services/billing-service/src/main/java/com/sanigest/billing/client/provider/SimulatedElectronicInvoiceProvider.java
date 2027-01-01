package com.sanigest.billing.client.provider;

import com.sanigest.billing.dtos.integration.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.result.ElectronicInvoiceResult;
import com.sanigest.billing.dtos.result.ElectronicVoidResult;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.SimulatedResult;
import com.sanigest.billing.exceptions.ElectronicProviderUnavailableException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * Simulated provider (development only): it neither signs nor sends anything. It answers what the company chose
 * in Comprobantes fiscales. The QR points to a domain that does not exist, so that nobody mistakes it for one of
 * the DGII's.
 */
public class SimulatedElectronicInvoiceProvider implements ElectronicInvoiceProvider {

    static final String REJECTED = "El RNC del comprador no está activo en la DGII";
    static final String VOID_REJECTED = "El rango no está autorizado para la empresa";
    static final String CONDITIONAL = "El correo del comprador no tiene un formato válido";

    /** The answer each company chose. */
    private final LongFunction<SimulatedResult> chosen;
    private final Clock clock;

    public SimulatedElectronicInvoiceProvider(LongFunction<SimulatedResult> chosen, Clock clock) {
        this.chosen = chosen;
        this.clock = clock;
    }

    @Override
    public boolean simulated() {
        return true;
    }

    @Override
    public ElectronicInvoiceResult submit(ElectronicInvoiceDocument document) {
        var fiscal = document.document();
        var result = resultFor(document);
        String code = UUID.nameUUIDFromBytes((document.issuerTaxId() + fiscal.getNcf()).getBytes(StandardCharsets.UTF_8))
            .toString().substring(0, 6).toUpperCase(java.util.Locale.ROOT);
        String qr = "https://dgii-simulada.invalid/ConsultaTimbre?RncEmisor=" + encode(document.issuerTaxId())
            + "&ENCF=" + fiscal.getNcf() + "&MontoTotal=" + fiscal.getTotal().toPlainString()
            + "&CodigoSeguridad=" + code;
        return new ElectronicInvoiceResult(toStatus(result), messageFor(result), "SIM-" + fiscal.getNcf(), code, qr,
            clock.instant());
    }

    /** A submission in process stays that way until another response is chosen. */
    @Override
    public ElectronicInvoiceResult checkStatus(ElectronicInvoiceDocument document) {
        var result = resultFor(document);
        return new ElectronicInvoiceResult(toStatus(result), messageFor(result), null, null, null, null);
    }

    @Override
    public ElectronicVoidResult voidRange(VoidedRange range) {
        var result = resultFor(range.getCompanyId());
        // The DGII makes no remarks on a voiding: it only accepts or rejects it.
        return switch (result) {
            case REJECTED -> new ElectronicVoidResult(ElectronicStatus.REJECTED, VOID_REJECTED);
            case IN_PROCESS -> new ElectronicVoidResult(ElectronicStatus.IN_PROCESS, null);
            default -> new ElectronicVoidResult(ElectronicStatus.ACCEPTED, null);
        };
    }

    private SimulatedResult resultFor(ElectronicInvoiceDocument document) {
        return resultFor(document.document().getCompanyId());
    }

    private SimulatedResult resultFor(long companyId) {
        var result = chosen.apply(companyId);
        if (result == SimulatedResult.UNAVAILABLE) {
            throw new ElectronicProviderUnavailableException("Simulated DGII without a response");
        }
        return result;
    }

    private static ElectronicStatus toStatus(SimulatedResult result) {
        return ElectronicStatus.valueOf(result.name());
    }

    private static String messageFor(SimulatedResult result) {
        return switch (result) {
            case REJECTED -> REJECTED;
            case ACCEPTED_CONDITIONAL -> CONDITIONAL;
            default -> null;
        };
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
