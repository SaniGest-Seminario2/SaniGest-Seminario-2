package com.sanigest.http.response;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ErrorCatalogTest {

    @Test
    void separatesFieldsAndData() {
        assertEquals(List.of(
                new ErrorItem("rows[3].taxId", "required", Map.of(), "Es obligatorio"),
                new ErrorItem("name", "maxCharacters", Map.of("max", "150"), "Debe tener como máximo 150 caracteres")),
            ErrorCatalog.describe("rows[3].taxId: Es obligatorio; name: Debe tener como máximo 150 caracteres"));
    }

    @Test
    void keepsAMessageThatContainsSemicolonsAndColons() {
        assertEquals(List.of(
                new ErrorItem("checkoutId", "checkoutExpired", Map.of(), "El pago venció; inícielo de nuevo"),
                new ErrorItem("type", "valueNotAllowedList", Map.of("values", "A, B"), "Valor no permitido. Valores: A, B")),
            ErrorCatalog.describe("checkoutId: El pago venció; inícielo de nuevo; type: Valor no permitido. Valores: A, B"));
        assertEquals("resendLimit", ErrorCatalog
            .describe("Se alcanzó el máximo de reenvíos; revoque la invitación y cree una nueva").getFirst().code());
    }

    @Test
    void theMostSpecificMessageWins() {
        assertEquals("hoursBetween", ErrorCatalog.item(null, "Debe estar entre 1 y 24 horas").code());
        assertEquals("between", ErrorCatalog.item(null, "Debe estar entre 1 y 100").code());
        assertEquals("rangeEndBetween", ErrorCatalog.item(null, "Debe estar entre el primer número y 99").code());
    }

    @Test
    void anUnknownMessageKeepsItsText() {
        assertEquals(List.of(new ErrorItem("x", null, Map.of(), "Algo nuevo")), ErrorCatalog.describe("x: Algo nuevo"));
    }

    @Test
    void onlyErrorsThatTheUserCanFixCarryCodes() {
        assertNull(ApiResponse.success("ok", "Es obligatorio").errors());
        assertNull(ApiResponse.error("No se pudo procesar la solicitud", null).errors());
        assertEquals("rateLimited", ApiResponse
            .error("Demasiadas solicitudes. Intenta de nuevo en unos segundos", null).errors().getFirst().code());
    }
}
