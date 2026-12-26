package com.sanigest.purchasing.client;

import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.validation.DominicanTaxId;

import io.grpc.StatusRuntimeException;

import org.springframework.stereotype.Component;

/** RNC o cédula de la empresa, de Company Service (exige {@code COMPANY_READ} del usuario). Llamar fuera de la transacción. */
@Component
public class CompanyTaxIdClient {

    private final CompanyServiceClient client;

    public CompanyTaxIdClient(CompanyServiceClient client) {
        this.client = client;
    }

    /** Solo dígitos; {@code null} si no tiene. */
    public String taxId(long companyId, String authorization) {
        try {
            return DominicanTaxId.normalize(client.getCompanyBlocking(GetCompanyRequest.newBuilder().setCompanyId(companyId).build(),
                authorization).getTaxId());
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
    }
}
