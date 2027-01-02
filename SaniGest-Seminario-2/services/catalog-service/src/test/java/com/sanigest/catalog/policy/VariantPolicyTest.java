package com.sanigest.catalog.policy;

import static com.sanigest.catalog.support.ProductCommands.service;
import static com.sanigest.catalog.support.ProductCommands.untracked;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.Product;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class VariantPolicyTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final ProductAttribute SIZE = new ProductAttribute("Talla", List.of("S", "M"));
    private static final ProductAttribute COLOR = new ProductAttribute("Color", List.of("Rojo", "Azul"));
    private static final List<ProductAttribute> ATTRIBUTES = List.of(SIZE, COLOR);

    private static NewVariant variant(String... values) {
        return new NewVariant(List.of(values), null, null, null, null, null);
    }

    private static void assertRejected(String message, Executable call) {
        assertEquals(message, assertThrows(ServiceException.class, call).getMessage());
    }

    private static void assertAttributesRejected(String message, ProductAttribute... attributes) {
        assertRejected(message, () -> VariantPolicy.checkAttributes(List.of(), List.of(attributes)));
    }

    @Test
    void onlyAProductThatIsNotAVariantCanHaveThem() {
        var shirt = Product.create(untracked(10, "Camiseta", "CAM"), "CAM", ACTOR);
        assertDoesNotThrow(() -> VariantPolicy.checkParent(shirt));
        assertRejected("productId: variantsOnlyProducts",
            () -> VariantPolicy.checkParent(Product.create(service(10, "Asesoría", "ASE"), "ASE", ACTOR)));
        shirt.becomeVariantOf(UUID.randomUUID(), List.of(new ProductAttribute("Talla", List.of("M"))));
        assertRejected("productId: variantOfVariant", () -> VariantPolicy.checkParent(shirt));
    }

    @Test
    void attributesAreUpToThreeWithDifferentNamesAndValues() {
        assertDoesNotThrow(() -> VariantPolicy.checkAttributes(List.of(), ATTRIBUTES));
        assertAttributesRejected("attributes: countBetween(min=1|max=3)");
        assertAttributesRejected("attributes: countBetween(min=1|max=3)", SIZE, COLOR, SIZE, COLOR);
        assertAttributesRejected("attributes[1].name: variantAttributeRepeated", SIZE, new ProductAttribute("talla", List.of("L")));
        assertAttributesRejected("attributes[0].values: variantAttributeRepeated", new ProductAttribute("Color", List.of("Marrón", "marron")));
        assertAttributesRejected("attributes[0].name: required; attributes[0].values: countBetween(min=1|max=100)",
            new ProductAttribute("", List.of()));
        assertAttributesRejected("attributes[0].values: maxCharacters(max=50)", new ProductAttribute("Color", List.of("a".repeat(51))));
    }

    @Test
    void attributesInUseOnlyReceiveMoreValues() {
        assertDoesNotThrow(() -> VariantPolicy.checkAttributes(ATTRIBUTES,
            List.of(new ProductAttribute("Talla", List.of("S", "M", "L")), COLOR)));
        for (var changed : List.of(List.of(SIZE), List.of(COLOR, SIZE), List.of(new ProductAttribute("Talla", List.of("S")), COLOR),
                List.of(new ProductAttribute("Tamaño", SIZE.values()), COLOR))) {
            assertRejected("attributes: variantAttributesLocked", () -> VariantPolicy.checkAttributes(ATTRIBUTES, changed));
        }
    }

    @Test
    void eachCombinationExistsOnceAndUsesTheValuesOfTheParent() {
        var existing = List.of(List.of("S", "Rojo"));
        assertDoesNotThrow(() -> VariantPolicy.checkVariants(ATTRIBUTES, existing, List.of(variant("S", "Azul"), variant("M", "Rojo"))));
        assertRejected("variants: required", () -> VariantPolicy.checkVariants(ATTRIBUTES, existing, List.of()));
        assertRejected("variants[0].values: variantExists; variants[2].values: variantExists", () -> VariantPolicy.checkVariants(ATTRIBUTES,
            existing, List.of(variant("S", "Rojo"), variant("M", "Azul"), variant("M", "Azul"))));
        assertRejected("variants[0].values: variantValueUnknown; variants[1].values: variantValueUnknown", () -> VariantPolicy.checkVariants(
            ATTRIBUTES, existing, List.of(variant("XL", "Rojo"), variant("M"))));
    }

    @Test
    void aParentHasAtMostAHundred() {
        var numbers = new ProductAttribute("Número", IntStream.rangeClosed(1, 100).mapToObj(String::valueOf).toList());
        var all = numbers.values().stream().map(VariantPolicyTest::variant).toList();
        assertDoesNotThrow(() -> VariantPolicy.checkVariants(List.of(numbers), List.of(), all));
        assertRejected("variants: variantsMax(max=100)",
            () -> VariantPolicy.checkVariants(List.of(numbers), Collections.singletonList(List.of("1")), all));
    }

    @Test
    void theNameTellsThemApart() {
        var combination = VariantPolicy.combine(ATTRIBUTES, List.of("M", "Rojo"));
        assertEquals(List.of(new ProductAttribute("Talla", List.of("M")), new ProductAttribute("Color", List.of("Rojo"))), combination);
        assertEquals("Camiseta - M / Rojo", VariantPolicy.nameOf("Camiseta", combination));
    }
}
