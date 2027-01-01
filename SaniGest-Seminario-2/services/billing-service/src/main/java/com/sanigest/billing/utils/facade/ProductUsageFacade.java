package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.repository.ProductUsageRepository;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Whether the documents mention an item, for whoever is about to change it in the catalog. It reveals nothing else about them. */
@Component
public class ProductUsageFacade {

    private final CompanyPermissionClient permissions;
    private final ProductUsageRepository usage;

    public ProductUsageFacade(CompanyPermissionClient permissions, ProductUsageRepository usage) {
        this.permissions = permissions;
        this.usage = usage;
    }

    public boolean isInUse(long companyId, UUID productId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.PRODUCTS_UPDATE.name(), authorization);
        return usage.isInUse(companyId, productId);
    }
}
