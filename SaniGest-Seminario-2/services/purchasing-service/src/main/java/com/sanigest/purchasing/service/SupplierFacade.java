package com.sanigest.purchasing.service;

import com.sanigest.errors.ImportRows;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.ImportResult;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.SupplierDetail;
import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.dtos.UpdateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.policy.SupplierPolicy;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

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

    /** Importación: las mismas reglas y el mismo permiso que el alta, comprobados una vez para todas las filas. */
    public ImportResult importAll(long companyId, List<CreateSupplierCommand> rows, boolean validateOnly,
            String authorization) {
        var normalized = ImportRows.map(rows, SupplierPolicy::apply);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, PurchasingPermission.SUPPLIERS_CREATE.name(), authorization);
        return service.importAll(companyId, normalized, actor.userId(), validateOnly);
    }

    /**
     * Listado: exige {@code SUPPLIERS_READ}; el saldo pendiente, además, los permisos de Cuentas por pagar (llega
     * {@code null} sin ellos). Una sola llamada a Company Service decide ambos. No resuelve el actor con User Service: {@code CheckPermissions} ya
     * evalúa la membresía ACTIVE del usuario del JWT y la lectura no registra autoría.
     */
    public <T> PageResult<T> list(SupplierQuery query, String authorization,
            BiFunction<Supplier, BigDecimal, T> mapper) {
        var visible = authorize(query.companyId(), PurchasingPermission.SUPPLIERS_READ, authorization);
        return service.list(query, visible, mapper);
    }

    /** Ficha: los mismos permisos que el listado. */
    public SupplierDetail get(long companyId, UUID supplierId, String authorization) {
        var visible = authorize(companyId, PurchasingPermission.SUPPLIERS_READ, authorization);
        return new SupplierDetail(service.get(companyId, supplierId),
            service.outstanding(companyId, supplierId, visible));
    }

    /**
     * Edición con las mismas reglas que el alta. No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía
     * y el proveedor solo guarda quién lo registró.
     */
    public SupplierDetail update(UpdateSupplierCommand command, String authorization) {
        var normalized = new UpdateSupplierCommand(command.supplierId(), command.expectedVersion(),
            SupplierPolicy.apply(command.values()));
        var visible = authorize(normalized.companyId(), PurchasingPermission.SUPPLIERS_UPDATE, authorization);
        return new SupplierDetail(service.update(normalized),
            service.outstanding(normalized.companyId(), normalized.supplierId(), visible));
    }

    /**
     * Exige {@code required} y devuelve los tipos de cuentas por pagar que puede ver, con la misma regla que
     * {@link PayableFacade}: {@code PAYABLES_READ} más el permiso de lectura de cada tipo. Vacío ⇒ no ve el saldo.
     */
    private Set<PurchaseType> authorize(long companyId, PurchasingPermission required, String authorization) {
        String payables = PurchasingPermission.PAYABLES_READ.name();
        var asked = new HashSet<>(Set.of(required.name(), payables));
        for (PurchaseType type : PurchaseType.values()) asked.add(type.readPermission().name());
        var granted = permissions.grantedPermissions(companyId, asked, authorization);
        if (!granted.contains(required.name())) {
            throw PayableFacade.denied();
        }
        var visible = EnumSet.noneOf(PurchaseType.class);
        for (PurchaseType type : PurchaseType.values()) {
            if (granted.contains(payables) && granted.contains(type.readPermission().name())) visible.add(type);
        }
        return visible;
    }
}
