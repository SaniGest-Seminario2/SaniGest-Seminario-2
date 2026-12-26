package com.sanigest.customer.service;

import com.sanigest.customer.client.CompanyPermissionClient;
import com.sanigest.customer.client.CurrentUserResolver;
import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.dtos.CustomerPage;
import com.sanigest.customer.dtos.CustomerQuery;
import com.sanigest.customer.dtos.ImportResult;
import com.sanigest.customer.dtos.UpdateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.CustomerPermission;
import com.sanigest.customer.policy.CustomerPolicy;
import com.sanigest.errors.ImportRows;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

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

    /** Importación: las mismas reglas y el mismo permiso que el alta, comprobados una vez para todas las filas. */
    public ImportResult importAll(long companyId, List<CreateCustomerCommand> rows, boolean validateOnly,
            String authorization) {
        var normalized = ImportRows.map(rows, CustomerPolicy::apply);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_CREATE.name(), authorization);
        return service.importAll(companyId, normalized, actor.userId(), validateOnly);
    }

    /** Edición: exige {@code CUSTOMERS_UPDATE}, también con la suscripción vencida (docs/subscriptions.md). */
    public Customer update(UpdateCustomerCommand command, String authorization) {
        var normalized = CustomerPolicy.apply(command.values());
        permissions.requirePermission(normalized.companyId(), CustomerPermission.CUSTOMERS_UPDATE.name(),
            authorization);
        return service.update(new UpdateCustomerCommand(command.customerId(), command.expectedVersion(), normalized));
    }

    /**
     * Ficha: exige {@code CUSTOMERS_READ}. No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía y la
     * lectura no registra autoría. También la usa Billing Service (delegada) para validar el cliente de una factura.
     */
    public Customer get(long companyId, UUID customerId, String authorization) {
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.get(companyId, customerId);
    }

    /** Clientes de un archivo importado en Billing Service (delegada): exige {@code CUSTOMERS_READ}. */
    public List<Customer> find(long companyId, List<String> taxIds, List<String> names, String authorization) {
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.find(companyId, taxIds, names);
    }

    /** Listado: exige {@code CUSTOMERS_READ}. */
    public <T> CustomerPage<T> list(CustomerQuery query, String authorization, Function<Customer, T> mapper) {
        permissions.requirePermission(query.companyId(), CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.list(query, mapper);
    }
}
