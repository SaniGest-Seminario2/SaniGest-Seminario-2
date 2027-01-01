package com.sanigest.validation.utils.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class LanguagesTest {

    @ParameterizedTest
    @ValueSource(strings = {"AR", "BO", "CL", "CO", "CR", "CU", "DO", "EC", "ES", "GQ", "GT", "HN", "MX", "NI", "PA",
        "PE", "PR", "PY", "SV", "UY", "VE"})
    void spanishSpeakingCountriesStartInSpanish(String country) {
        assertEquals("es-DO", Languages.languageOf(country));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"US", "BR", "HT", "FR", "ZZ", ""})
    void anyOtherCountryStartsInEnglish(String country) {
        assertEquals("en-US", Languages.languageOf(country));
    }
}
