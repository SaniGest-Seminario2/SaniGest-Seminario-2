package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.dtos.SalePage;
import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.BillingPermission;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orquesta la consulta de ventas: autorización en Company Service ({@code SALES_READ}: OWNER, ADMIN, BILLER, CASHIER,
 * ACCOUNTANT y VIEWER) <b>fuera</b> de la transacción; después delega en {@link SaleService}.
 */
@Component
public class SaleFacade {

    private static final String READ = BillingPermission.SALES_READ.name();

    private final CompanyPermissionClient permissions;
    private final SaleService service;

    public SaleFacade(CompanyPermissionClient permissions, SaleService service) {
        this.permissions = permissions;
        this.service = service;
    }

    public <T> SalePage<T> list(SaleQuery query, String authorization, Function<Invoice, T> mapper) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.list(query, mapper);
    }

    public <T> T get(long companyId, UUID invoiceId, String authorization, Function<Invoice, T> mapper) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.get(companyId, invoiceId, mapper);
    }
}
