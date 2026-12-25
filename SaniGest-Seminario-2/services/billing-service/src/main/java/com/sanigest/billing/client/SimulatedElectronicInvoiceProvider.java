package com.sanigest.billing.client;

import com.sanigest.billing.dtos.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.ElectronicInvoiceResult;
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
        var invoice = document.invoice();
        var result = resultFor(document);
        String code = UUID.nameUUIDFromBytes((document.issuerTaxId() + invoice.getNcf()).getBytes(StandardCharsets.UTF_8))
            .toString().substring(0, 6).toUpperCase(java.util.Locale.ROOT);
        String qr = "https://dgii-simulada.invalid/ConsultaTimbre?RncEmisor=" + encode(document.issuerTaxId())
            + "&ENCF=" + invoice.getNcf() + "&MontoTotal=" + invoice.getTotal().toPlainString()
            + "&CodigoSeguridad=" + code;
        return new ElectronicInvoiceResult(status(result), message(result), "SIM-" + invoice.getNcf(), code, qr,
            clock.instant());
    }

    /** Un envío en proceso sigue así hasta que se elige otra respuesta. */
    @Override
    public ElectronicInvoiceResult status(ElectronicInvoiceDocument document) {
        var result = resultFor(document);
        return new ElectronicInvoiceResult(status(result), message(result), null, null, null, null);
    }

    private SimulatedResult resultFor(ElectronicInvoiceDocument document) {
        var result = simulation.get(document.invoice().getCompanyId());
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
