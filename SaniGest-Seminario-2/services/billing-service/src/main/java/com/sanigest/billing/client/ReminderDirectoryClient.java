package com.sanigest.billing.client;

import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.contract.company.v1.GetReminderSenderRequest;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.grpc.company.CompanyAutomationClient;
import com.sanigest.grpc.customer.CustomerAutomationClient;

import io.grpc.StatusRuntimeException;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * De quién y para quién es un recordatorio automático. <b>Sin usuario</b>: solo lo usa {@code AutomaticReminders}, con la
 * credencial de Billing Service. Lo que pide una persona va por {@link InvoiceSenderClient} y {@link CustomerLookupClient}.
 * Llamadas remotas: fuera de la transacción.
 */
@Component
public class ReminderDirectoryClient {

    private final CompanyAutomationClient companies;
    private final CustomerAutomationClient customers;

    public ReminderDirectoryClient(CompanyAutomationClient companies, CustomerAutomationClient customers) {
        this.companies = companies;
        this.customers = customers;
    }

    /**
     * @return vacío si el plan no los incluye o la suscripción está en solo lectura
     * @throws com.sanigest.errors.ServiceException si Company Service no responde o falla
     */
    public Optional<InvoiceSender> sender(long companyId) {
        try {
            var sender = companies.getReminderSender(GetReminderSenderRequest.newBuilder().setCompanyId(companyId).build());
            return sender.getAllowed() ? Optional.of(new InvoiceSender(sender.getDisplayName(), blankToNull(sender.getEmail()),
                false, null, blankToNull(sender.getTaxId()), false)) : Optional.empty();
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
    }

    /**
     * @return vacío si el cliente no tiene correo
     * @throws com.sanigest.errors.ServiceException si Customer Service no responde o falla
     */
    public Optional<String> customerEmail(long companyId, UUID customerId) {
        try {
            return Optional.ofNullable(blankToNull(customers.getReminderContact(GetReminderContactRequest.newBuilder()
                .setCompanyId(companyId).setCustomerId(customerId.toString()).build()).getEmail()));
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "clientes");
        }
    }

    private static String blankToNull(String value) {
        return value.isBlank() ? null : value.strip();
    }
}
