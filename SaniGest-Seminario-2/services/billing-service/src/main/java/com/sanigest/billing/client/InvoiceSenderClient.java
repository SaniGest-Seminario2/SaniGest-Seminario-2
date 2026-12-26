package com.sanigest.billing.client;

import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.billing.entity.IssuerDetails;
import com.sanigest.contract.company.v1.GetInvoiceSenderRequest;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Objects;

import org.springframework.stereotype.Component;

/**
 * Datos de la empresa para emitir facturas y enviarlas por correo ({@code GetInvoiceSender}). Con el JWT del usuario: Company
 * Service exige su {@code COMPANY_READ}, que tiene cualquier miembro. Llamada remota con deadline: invocarla fuera de
 * la transacción. Fail-closed: si Company Service no responde, la emisión falla en lugar de omitir el correo en
 * silencio.
 */
@Component
public class InvoiceSenderClient {

    private final CompanyServiceClient client;

    public InvoiceSenderClient(CompanyServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /** Prefijo del número de las cotizaciones, de la configuración de la empresa. */
    public String quotePrefix(long companyId, String authorization) {
        try {
            String prefix = blankToNull(client.getInvoiceSender(
                GetInvoiceSenderRequest.newBuilder().setCompanyId(companyId).build(), authorization).getQuotePrefix());
            return prefix == null ? "COT-" : prefix;
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
    }

    /** @throws com.sanigest.errors.ServiceException si Company Service deniega, no responde o falla */
    public InvoiceSender get(long companyId, String authorization) {
        try {
            var response = client.getInvoiceSender(
                GetInvoiceSenderRequest.newBuilder().setCompanyId(companyId).build(), authorization);
            return new InvoiceSender(response.getDisplayName(), blankToNull(response.getEmail()),
                response.getEmailInvoiceOnIssue(), blankToNull(response.getInvoiceFooter()),
                blankToNull(response.getTaxId()), response.getElectronicInvoicing(),
                new IssuerDetails(blankToNull(response.getLegalName()), blankToNull(response.getAddress()),
                    blankToNull(response.getMunicipality()), blankToNull(response.getProvince())));
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
