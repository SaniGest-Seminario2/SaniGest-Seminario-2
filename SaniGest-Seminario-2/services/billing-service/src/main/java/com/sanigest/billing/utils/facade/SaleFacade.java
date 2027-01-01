package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.billing.dtos.page.SalePage;
import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.service.SaleService;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates the sales query: authorization in Company Service ({@code SALES_READ}: OWNER, ADMIN, BILLER,
 * ACCOUNTANT and VIEWER) <b>outside</b> the transaction; then it delegates to {@link SaleService}.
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
