package com.sanigest.purchasing.service;

import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.dtos.UpdateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.policy.SupplierPolicy;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orquesta un caso de uso: reglas de negocio, identidad del actor (User Service) y autorización (Company Service)
 * <b>fuera</b> de la transacción, y después delega en {@link SupplierService} ({@code @Transactional}).
 * <p>
 * La autorización remota no es atómica con la escritura: una revocación que ocurra entre ambas no detiene esta alta o
 * edición. Es aceptable para proveedores (no es una operación sensible), igual que en clientes.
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

    /**
     * Listado: solo exige {@code SUPPLIERS_READ}. No resuelve el actor con User Service: {@code CheckPermissions} ya
     * evalúa la membresía ACTIVE del usuario del JWT y la lectura no registra autoría.
     */
    public <T> PageResult<T> list(SupplierQuery query, String authorization, Function<Supplier, T> mapper) {
        permissions.requirePermission(query.companyId(), PurchasingPermission.SUPPLIERS_READ.name(), authorization);
        return service.list(query, mapper);
    }

    /** Ficha: igual que el listado, solo exige {@code SUPPLIERS_READ}. */
    public Supplier get(long companyId, UUID supplierId, String authorization) {
        permissions.requirePermission(companyId, PurchasingPermission.SUPPLIERS_READ.name(), authorization);
        return service.get(companyId, supplierId);
    }

    /**
     * Edición con las mismas reglas que el alta. No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía
     * y el proveedor solo guarda quién lo registró.
     */
    public Supplier update(UpdateSupplierCommand command, String authorization) {
        var normalized = new UpdateSupplierCommand(command.supplierId(), command.expectedVersion(),
            SupplierPolicy.apply(command.values()));
        permissions.requirePermission(normalized.companyId(), PurchasingPermission.SUPPLIERS_UPDATE.name(),
            authorization);
        return service.update(normalized);
    }
}
