package com.sanigest.customer.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.dtos.command.UpdateCustomerCommand;
import com.sanigest.customer.dtos.page.CustomerPage;
import com.sanigest.customer.dtos.query.CustomerQuery;
import com.sanigest.customer.dtos.result.ImportResult;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.permission.CustomerPermission;
import com.sanigest.customer.policy.CustomerPolicy;
import com.sanigest.customer.service.CustomerService;
import com.sanigest.errors.utils.ImportRows;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates a use case: business rules, actor identity (User Service) and authorization (Company Service)
 * <b>outside</b> the transaction, and then delegates to {@link CustomerService} ({@code @Transactional}).
 * <p>
 * The remote authorization is not atomic with the write: a revocation that happens between the two does not stop
 * this creation.
 * It is acceptable for creating customers (it is not a sensitive operation); if it were needed, Company Service
 * would have to issue a verifiable decision token.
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

    /** Import: the same rules and the same permission as creation, checked once for all the rows. */
    public ImportResult importAll(long companyId, List<CreateCustomerCommand> rows, boolean validateOnly,
            String authorization) {
        var normalized = ImportRows.map(rows, CustomerPolicy::apply);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_CREATE.name(), authorization);
        return service.importAll(companyId, normalized, actor.userId(), validateOnly);
    }

    /** Edit: it requires {@code CUSTOMERS_UPDATE}, also with an expired subscription. */
    public Customer update(UpdateCustomerCommand command, String authorization) {
        var normalized = CustomerPolicy.apply(command.values());
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(normalized.companyId(), CustomerPermission.CUSTOMERS_UPDATE.name(),
            authorization);
        return service.update(new UpdateCustomerCommand(command.customerId(), command.expectedVersion(), normalized),
            actor.userId());
    }

    /**
     * Record: it requires {@code CUSTOMERS_READ}. It does not resolve the actor: {@code CheckPermissions} already
     * evaluates their membership and reading records no authorship. Billing Service also uses it (delegated) to
     * validate an invoice's customer.
     */
    public Customer get(long companyId, UUID customerId, String authorization) {
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.get(companyId, customerId);
    }

    /** Customers of a file imported in Billing Service (delegated): it requires {@code CUSTOMERS_READ}. */
    public List<Customer> find(long companyId, List<String> taxIds, List<String> names, String authorization) {
        permissions.requirePermission(companyId, CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.find(companyId, taxIds, names);
    }

    /** List: requires {@code CUSTOMERS_READ}. */
    public <T> CustomerPage<T> list(CustomerQuery query, String authorization, Function<Customer, T> mapper) {
        permissions.requirePermission(query.companyId(), CustomerPermission.CUSTOMERS_READ.name(), authorization);
        return service.list(query, mapper);
    }
}
