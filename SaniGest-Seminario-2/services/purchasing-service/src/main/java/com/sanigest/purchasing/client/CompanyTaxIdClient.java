package com.sanigest.purchasing.client;

import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.validation.format.DominicanTaxId;

import io.grpc.StatusRuntimeException;

import org.springframework.stereotype.Component;

/** The company's RNC or national ID, from Company Service (it requires the user's {@code COMPANY_READ}). Call outside the transaction. */
@Component
public class CompanyTaxIdClient {

    private final CompanyServiceClient client;

    public CompanyTaxIdClient(CompanyServiceClient client) {
        this.client = client;
    }

    /** Digits only; {@code null} if it has none. */
    public String taxId(long companyId, String authorization) {
        try {
            return DominicanTaxId.normalize(client.getCompanyBlocking(GetCompanyRequest.newBuilder().setCompanyId(companyId).build(),
                authorization).getTaxId());
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "companies");
        }
    }
}
