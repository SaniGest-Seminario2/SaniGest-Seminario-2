package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.sanigest.billing.enums.CashFlowActivity;
import com.sanigest.billing.enums.MovementCategory;
import com.sanigest.billing.enums.MovementConcept;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.policy.MovementTexts;
import com.sanigest.validation.Languages;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class MovementCategoryTest {

    @Test
    void onlyAssetsAreInvestingAndOnlyPartnersAndLoansFinancing() {
        assertEquals(Stream.concat(SupplierPaymentMovementService.ASSETS.stream(),
            Stream.of(MovementCategory.OTHER_ASSET, MovementCategory.ASSET_REFUND)).toList(), of(CashFlowActivity.INVESTING));
        assertEquals(List.of(MovementCategory.OWNER_CONTRIBUTION, MovementCategory.LOAN_RECEIVED,
            MovementCategory.OWNER_WITHDRAWAL, MovementCategory.LOAN_REPAYMENT), of(CashFlowActivity.FINANCING));
    }

    private static List<MovementCategory> of(CashFlowActivity activity) {
        return Arrays.stream(MovementCategory.values())
            .filter(movementCategory -> movementCategory.activity() == activity).toList();
    }

    @Test
    void everythingTheCsvWritesHasItsNameInEveryLanguage() {
        var keys = Stream.of(
            Arrays.stream(MovementCategory.values()).map(movementCategory -> "category_" + movementCategory),
            Arrays.stream(MovementConcept.values()).map(movementConcept -> "concept_" + movementConcept),
            Arrays.stream(MovementType.values()).map(movementType -> "type_" + movementType),
            Arrays.stream(MovementOrigin.values()).map(movementOrigin -> "origin_" + movementOrigin),
            Arrays.stream(PaymentMethod.values()).map(paymentMethod -> "method_" + paymentMethod))
            .flatMap(methods -> methods).toList();
        for (String language : Languages.SUPPORTED) {
            keys.forEach(key -> assertFalse(MovementTexts.text(language, key).isBlank(), key));
        }
    }

    @Test
    void aTextFindsCategoriesAndConceptsByTheirNameInAnyLanguage() {
        assertEquals(Set.of(MovementCategory.BANK_FEES), MovementTexts.search("COMISIONES").categories());
        assertEquals(Set.of(MovementCategory.BANK_FEES), MovementTexts.search("bank fees").categories());
        assertEquals(Set.of(MovementConcept.CASH_SALE), MovementTexts.search("venta de contado").concepts());

        var search = MovementTexts.search("Devolución de CMP-12");
        assertEquals(Set.of(MovementConcept.REFUND), search.numbered());
        assertEquals("cmp-12", search.number());
        assertEquals(Set.of(), search.concepts());

        var nothing = MovementTexts.search("  ");
        assertEquals("", nothing.key());
        assertEquals(Set.of(), nothing.categories());
        assertEquals(Set.of(), nothing.concepts());
    }
}
