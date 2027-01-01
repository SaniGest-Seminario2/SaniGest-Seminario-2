package com.sanigest.catalog.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.catalog.client.ProductUsageClient;
import com.sanigest.catalog.dtos.command.CreateVariantsCommand;
import com.sanigest.catalog.dtos.view.ProductDetail;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.policy.VariantPolicy;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.service.VariantService;

import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Creation of variants: identity, permissions and the documents of other services <b>outside</b> the transaction, and then
 * {@link VariantService}. A document saved between that check and the change would keep mentioning the parent: it stays valid, because it
 * stores the name and the price, and the parent is refused from then on.
 */
@Component
public class VariantFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final ProductUsageClient usage;
    private final ProductService products;
    private final VariantService variants;

    public VariantFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, ProductUsageClient usage,
            ProductService products, VariantService variants) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.usage = usage;
        this.products = products;
        this.variants = variants;
    }

    /** It requires {@code PRODUCTS_CREATE}, for the variants, and {@code PRODUCTS_UPDATE}, for their parent. */
    public ProductDetail create(CreateVariantsCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        String create = CatalogPermission.PRODUCTS_CREATE.name();
        String update = CatalogPermission.PRODUCTS_UPDATE.name();
        var granted = permissions.grantedPermissions(command.companyId(), Set.of(create, update), authorization);
        CompanyPermissionClient.require(granted, create);
        CompanyPermissionClient.require(granted, update);
        var parent = products.get(command.companyId(), command.parentId());
        VariantPolicy.checkParent(parent);
        if (!parent.hasVariants() && usage.isInUse(command.companyId(), command.parentId(), authorization)) {
            throw VariantPolicy.parentInUse();
        }
        return new ProductDetail(variants.create(command, actor.userId()), null, null, true);
    }
}
