package com.sanigest.customer.service;

import com.sanigest.customer.client.CompanyPermissionClient;
import com.sanigest.customer.client.CurrentUserResolver;
import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.CustomerPermission;
import com.sanigest.customer.policy.CustomerPolicy;

import org.springframework.stereotype.Component;

/**
 * Orquesta un caso de uso: reglas de negocio, identidad del actor (User Service) y autorización (Company Service)
 * <b>fuera</b> de la transacción, y después delega en {@link CustomerService} ({@code @Transactional}).
 * <p>
 * La autorización remota no es atómica con la escritura: una revocación que ocurra entre ambas no detiene esta alta.
 * Es aceptable para crear clientes (no es una operación sensible); si se necesitara, Company Service tendría que
 * emitir un token de decisión verificable.
 */
@Component
public class CustomerFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CustomerService service;

    public CustomerFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerService service) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
    }

    public Customer create(CreateCustomerCommand command, String authorization) {
        var normalized = CustomerPolicy.apply(command);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(normalized.companyId(), CustomerPermission.CUSTOMERS_CREATE.name(),
            authorization);
        return service.create(normalized, actor.userId());
    }
}
