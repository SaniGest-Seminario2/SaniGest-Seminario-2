package com.sanigest.billing.client;

import com.sanigest.billing.dtos.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.ElectronicInvoiceResult;
import com.sanigest.billing.entity.VoidedRange;
import com.sanigest.billing.enums.ElectronicStatus;
import com.sanigest.billing.enums.SimulatedResult;
import com.sanigest.billing.repository.ElectronicSimulation;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;

/**
 * Proveedor simulado (solo desarrollo): no firma ni envía nada. Responde lo que la empresa eligió en Comprobantes
 * fiscales. El QR apunta a un dominio que no existe, para que nadie lo confunda con uno de la DGII.
 */
public class SimulatedElectronicInvoiceProvider implements ElectronicInvoiceProvider {

    static final String REJECTED = "El RNC del comprador no está activo en la DGII (rechazo simulado)";
    static final String VOID_REJECTED = "El rango no está autorizado para la empresa (rechazo simulado)";
    static final String CONDITIONAL = "El correo del comprador no tiene un formato válido (observación simulada)";

    private final ElectronicSimulation simulation;
    private final Clock clock;

    public SimulatedElectronicInvoiceProvider(ElectronicSimulation simulation, Clock clock) {
        this.simulation = simulation;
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
        return new ElectronicInvoiceResult(status(result), message(result), "SIM-" + fiscal.getNcf(), code, qr,
            clock.instant());
    }

    /** Un envío en proceso sigue así hasta que se elige otra respuesta. */
    @Override
    public ElectronicInvoiceResult status(ElectronicInvoiceDocument document) {
        var result = resultFor(document);
        return new ElectronicInvoiceResult(status(result), message(result), null, null, null, null);
    }

    @Override
    public ElectronicVoidResult voidRange(VoidedRange range) {
        var result = resultFor(range.getCompanyId());
        // La DGII no hace observaciones a una anulación: solo la acepta o la rechaza.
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
        var result = simulation.get(companyId);
        if (result == SimulatedResult.UNAVAILABLE) {
            throw new ElectronicProviderUnavailableException("DGII simulada sin respuesta");
        }
        return result;
    }

    private static ElectronicStatus status(SimulatedResult result) {
        return ElectronicStatus.valueOf(result.name());
    }

    private static String message(SimulatedResult result) {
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
