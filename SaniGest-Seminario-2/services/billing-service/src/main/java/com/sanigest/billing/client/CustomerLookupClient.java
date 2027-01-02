package com.sanigest.billing.client;

import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.FindCustomersRequest;
import com.sanigest.contract.customer.v1.GetCustomerRequest;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.grpc.customer.CustomerServiceClient;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Customer of the invoice, which lives in Customer Service ({@code GetCustomer}). It is queried with the user's JWT,
 * so Customer Service requires their {@code CUSTOMERS_READ} and filters by company. Remote call with a deadline:
 * call it outside the transaction. Fail-closed. The response has personal data: it is not logged.
 */
@Component
public class CustomerLookupClient {

    private final CustomerServiceClient client;

    public CustomerLookupClient(CustomerServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * @return empty if the customer does not exist in the company
     * @throws com.sanigest.errors.exceptions.ServiceException if Customer Service denies, does not answer or
     * fails
     */
    public Optional<InvoiceCustomer> find(long companyId, UUID customerId, String authorization) {
        try {
            var customer = client.getCustomer(GetCustomerRequest.newBuilder()
                .setCompanyId(companyId).setCustomerId(customerId.toString()).build(), authorization);
            String taxId = customer.getTaxId().isBlank() ? null : customer.getTaxId();
            String email = customer.getEmail().isBlank() ? null : customer.getEmail().strip();
            return Optional.of(new InvoiceCustomer(customerId, customer.getFullName(), taxId,
                customer.getStatus() == CustomerStatus.CUSTOMER_STATUS_ACTIVE, email, category(customer.getCategory())));
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(exception.getStatus(), "customers");
        }
    }

    /** An unknown one does not prevent invoicing: the customer has no prices for their category. */
    private static String category(CustomerCategory category) {
        return switch (category) {
            case CUSTOMER_CATEGORY_UNSPECIFIED, UNRECOGNIZED -> null;
            default -> category.name().substring("CUSTOMER_CATEGORY_".length());
        };
    }

    /**
     * Customers with any of the documents (digits only) or names, up to 100 of each; those that do not exist do not appear.
     *
     * @throws com.sanigest.errors.exceptions.ServiceException if Customer Service denies, does not answer or fails
     */
    public List<InvoiceCustomer> findAll(long companyId, List<String> taxIds, List<String> names, String authorization) {
        try {
            return client.findCustomers(FindCustomersRequest.newBuilder().setCompanyId(companyId).addAllTaxIds(taxIds)
                    .addAllFullNames(names).build(), authorization).getCustomersList().stream()
                .map(customerMatch -> new InvoiceCustomer(UUID.fromString(customerMatch.getId()),
                    customerMatch.getFullName(),
                    customerMatch.getTaxId().isBlank() ? null : customerMatch.getTaxId(), true))
                .toList();
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "customers");
        }
    }
}
