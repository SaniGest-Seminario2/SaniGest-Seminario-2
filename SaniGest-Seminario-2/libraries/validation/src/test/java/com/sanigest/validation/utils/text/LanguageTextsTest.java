package com.sanigest.validation.utils.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class LanguageTextsTest {

    private enum Fruit { APPLE, PINEAPPLE }

    private final LanguageTexts texts = LanguageTexts.load("fruits");

    @Test
    void givesTheTextOfTheLanguage() {
        assertEquals("Piña", texts.text("es-DO", "fruit_PINEAPPLE"));
        assertEquals("Pineapple", texts.text("en-US", "fruit_PINEAPPLE"));
        assertThrows(IllegalStateException.class, () -> texts.text("fr-FR", "fruit_APPLE"));
        assertThrows(IllegalStateException.class, () -> texts.text("es-DO", "fruit_PEAR"));
    }

    @Test
    void putsTheDataInItsPlaceWithoutReadingItAgain() {
        assertEquals("Hello {count} $1: 3 fruits", texts.text("en-US", "greeting", Map.of("name", "{count} $1", "count", "3")));
        assertThrows(IllegalStateException.class, () -> texts.text("en-US", "greeting", Map.of("name", "Ana")));
        assertThrows(IllegalStateException.class, () -> LanguageTexts.load("otherdata"));
    }

    @Test
    void findsAValueByItsNameInAnyLanguage() {
        assertEquals(Set.of(Fruit.PINEAPPLE), texts.findMatching(Fruit.class, "fruit_", " PINA "));
        assertEquals(Set.of(Fruit.APPLE, Fruit.PINEAPPLE), texts.findMatching(Fruit.class, "fruit_", "apple"));
        assertEquals(Set.of(), texts.findMatching(Fruit.class, "fruit_", " "));
        assertEquals(Set.of(), texts.findMatching(Fruit.class, "fruit_", null));
    }

    @Test
    void doesNotLoadIfALanguageLacksATextOrItsFile() {
        assertThrows(IllegalStateException.class, () -> LanguageTexts.load("uneven"));
        assertThrows(IllegalStateException.class, () -> LanguageTexts.load("missing"));
    }
}
