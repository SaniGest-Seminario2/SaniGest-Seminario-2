package com.sanigest.catalog.utils.facade;

import static com.sanigest.catalog.support.ProductCommands.untracked;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.catalog.client.ProductUsageClient;
import com.sanigest.catalog.dtos.command.CreateVariantsCommand;
import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.service.VariantService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VariantFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final List<ProductAttribute> ATTRIBUTES = List.of(new ProductAttribute("Talla", List.of("S")));

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final ProductUsageClient usage = mock(ProductUsageClient.class);
    private final ProductService products = mock(ProductService.class);
    private final VariantService variants = mock(VariantService.class);
    private final VariantFacade facade = new VariantFacade(users, permissions, usage, products, variants);

    private final Product shirt = Product.create(untracked(10, "Camiseta", "CAM"), "CAM", ACTOR);
    private final CreateVariantsCommand command = new CreateVariantsCommand(10, shirt.getId(), 0, ATTRIBUTES,
        List.of(new NewVariant(List.of("S"), null, null, null, null, null)), false, ProductTracking.NONE, null);

    @BeforeEach
    void setUp() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        grant("PRODUCTS_CREATE", "PRODUCTS_UPDATE");
        when(products.get(10, shirt.getId())).thenReturn(shirt);
        when(variants.create(command, ACTOR)).thenReturn(shirt);
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), any(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void createsThemIfNoDocumentMentionsTheItem() {
        assertSame(shirt, facade.create(command, TOKEN).product());
        verify(usage).isInUse(10, shirt.getId(), TOKEN);
    }

    @Test
    void bothPermissionsAreRequired() {
        for (String only : List.of("PRODUCTS_CREATE", "PRODUCTS_UPDATE")) {
            grant(only);
            assertEquals(ErrorCode.PERMISSION_DENIED,
                assertThrows(ServiceException.class, () -> facade.create(command, TOKEN)).getCode(), only);
        }
        verifyNoInteractions(products, usage, variants);
    }

    @Test
    void anItemInADocumentOrThatCannotBeCheckedStaysAsItWas() {
        when(usage.isInUse(10, shirt.getId(), TOKEN)).thenReturn(true);
        assertEquals("productId: variantParentInUse",
            assertThrows(ServiceException.class, () -> facade.create(command, TOKEN)).getMessage());
        when(usage.isInUse(10, shirt.getId(), TOKEN)).thenThrow(new ServiceException(ErrorCode.UNAVAILABLE, "x"));
        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        verifyNoInteractions(variants);
    }

    /** It was checked when it became the parent, and since then no document accepts it. */
    @Test
    void aParentIsNotCheckedAgain() {
        shirt.becomeParent(ATTRIBUTES);
        facade.create(command, TOKEN);
        verifyNoInteractions(usage);
    }
}
