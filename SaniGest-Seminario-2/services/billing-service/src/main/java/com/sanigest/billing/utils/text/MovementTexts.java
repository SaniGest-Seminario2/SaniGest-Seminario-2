package com.sanigest.billing.utils.text;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementConcept;
import com.sanigest.validation.utils.text.LanguageTexts;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

/** What a movement says in each language, for the CSV and the search. */
public final class MovementTexts {

    private static final LanguageTexts TEXTS = LanguageTexts.load("movements");
    private static final String NUMBER = "{number}";
    private static final String ACCOUNT_NAME = "accountName_";

    private MovementTexts() {}

    public static String text(String language, String key) {
        return TEXTS.text(language, key);
    }

    /** The concept a person wrote, or the system's. */
    public static String describeConcept(String language, Movement movement) {
        return movement.getConceptCode() == null ? movement.getConcept()
            : text(language, "concept_" + movement.getConceptCode()).replace(NUMBER, movement.getSourceNumber());
    }

    /** @param nameCode {@code null} if the company wrote the name */
    public static String describeAccount(String language, String name, MoneyAccountName nameCode) {
        return nameCode == null ? name : text(language, ACCOUNT_NAME + nameCode);
    }

    /** The name of an initial account in every language. */
    public static Collection<String> accountNames(MoneyAccountName nameCode) {
        return TEXTS.everyLanguage(ACCOUNT_NAME + nameCode);
    }

    public static Search search(String text) {
        String key = LanguageTexts.foldText(text);
        var concepts = EnumSet.noneOf(MovementConcept.class);
        var numbered = EnumSet.noneOf(MovementConcept.class);
        String number = "";
        for (var concept : MovementConcept.values()) {
            for (String template : TEXTS.everyLanguage("concept_" + concept)) {
                String words = LanguageTexts.foldText(template).replace(NUMBER, "");
                if (!key.isEmpty() && words.contains(key)) concepts.add(concept);
                if (template.contains(NUMBER) && key.startsWith(words)) {
                    numbered.add(concept);
                    number = key.substring(words.length());
                }
            }
        }
        return new Search(key, TEXTS.findMatching(MovementCategory.class, "category_", text), concepts, numbered,
            number);
    }

    /**
     * What a text may refer to besides the number, the written concept and the reference.
     *
     * @param key        the text without accents or uppercase
     * @param categories their name contains it
     * @param concepts   their words contain it ("cobro")
     * @param numbered   the text is their words and part of a number ("cobro de fac-12")
     * @param number     that part
     */
    public record Search(String key, Set<MovementCategory> categories, Set<MovementConcept> concepts,
            Set<MovementConcept> numbered, String number) {}
}
