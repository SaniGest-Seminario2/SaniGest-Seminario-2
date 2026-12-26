package com.sanigest.billing.client;

import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.FindCustomersRequest;
import com.sanigest.contract.customer.v1.GetCustomerRequest;
import com.sanigest.grpc.customer.CustomerServiceClient;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Cliente de la factura, que vive en Customer Service ({@code GetCustomer}). Se consulta con el JWT del usuario, así
 * que Customer Service exige su {@code CUSTOMERS_READ} y filtra por empresa. Llamada remota con deadline: invocarla
 * fuera de la transacción. Fail-closed. La respuesta tiene datos personales: no se registra.
 */
@Component
public class CustomerLookupClient {

    private final CustomerServiceClient client;

    public CustomerLookupClient(CustomerServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * @return vacío si el cliente no existe en la empresa
     * @throws com.sanigest.errors.ServiceException si Customer Service deniega, no responde o falla
     */
    public Optional<InvoiceCustomer> find(long companyId, UUID customerId, String authorization) {
        try {
            var customer = client.getCustomer(GetCustomerRequest.newBuilder()
                .setCompanyId(companyId).setCustomerId(customerId.toString()).build(), authorization);
            String taxId = customer.getTaxId().isBlank() ? null : customer.getTaxId();
            String email = customer.getEmail().isBlank() ? null : customer.getEmail().strip();
            return Optional.of(new InvoiceCustomer(customerId, customer.getFullName(), taxId,
                customer.getStatus() == CustomerStatus.CUSTOMER_STATUS_ACTIVE, email));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(e.getStatus(), "clientes");
        }
    }

    /**
     * Clientes con alguno de los documentos (solo dígitos) o nombres, hasta 100 de cada uno; los que no existen no aparecen.
     *
     * @throws com.sanigest.errors.ServiceException si Customer Service deniega, no responde o falla
     */
    public List<InvoiceCustomer> findAll(long companyId, List<String> taxIds, List<String> names, String authorization) {
        try {
            return client.findCustomers(FindCustomersRequest.newBuilder().setCompanyId(companyId).addAllTaxIds(taxIds)
                    .addAllFullNames(names).build(), authorization).getCustomersList().stream()
                .map(c -> new InvoiceCustomer(UUID.fromString(c.getId()), c.getFullName(),
                    c.getTaxId().isBlank() ? null : c.getTaxId(), true))
                .toList();
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "clientes");
        }
    }
}
