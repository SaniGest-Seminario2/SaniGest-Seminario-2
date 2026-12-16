package com.sanigest.purchasing.service;

import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.policy.SupplierPolicy;

import org.springframework.stereotype.Component;

/**
 * Orquesta un caso de uso: reglas de negocio, identidad del actor (User Service) y autorización (Company Service)
 * <b>fuera</b> de la transacción, y después delega en {@link SupplierService} ({@code @Transactional}).
 * <p>
 * La autorización remota no es atómica con la escritura: una revocación que ocurra entre ambas no detiene esta alta.
 * Es aceptable para crear proveedores (no es una operación sensible), igual que en clientes.
 */
@Component
public class SupplierFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SupplierService service;

    public SupplierFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            SupplierService service) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
    }

    public Supplier create(CreateSupplierCommand command, String authorization) {
        var normalized = SupplierPolicy.apply(command);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(normalized.companyId(), PurchasingPermission.SUPPLIERS_CREATE.name(),
            authorization);
        return service.create(normalized, actor.userId());
    }
}
