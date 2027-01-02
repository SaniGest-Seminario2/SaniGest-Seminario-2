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
                new ErrorItem("rows[3].taxId", "required", Map.of(), "Required"),
                new ErrorItem("name", "between", Map.of("min", "1", "max", "150"), "Must be between 1 and 150")),
            ErrorCatalog.describe("rows[3].taxId: required; name: between(min=1|max=150)"));
        assertEquals("resendLimit", ErrorCatalog.describe("resendLimit").getFirst().code());
    }

    @Test
    void aPieceOfDataMayContainTheSeparators() {
        var items = ErrorCatalog.describe("type: valueNotAllowedList(values=A|B, (C); D); name: required");
        assertEquals(List.of("type", "name"), items.stream().map(ErrorItem::field).toList());
        assertEquals("A|B, (C); D", items.getFirst().params().get("values"));
    }

    @Test
    void anUnknownCodeOrOneWithoutItsDataHasNoCode() {
        for (String message : List.of("somethingNew", "Something new", "maxCharacters", "maxCharacters(min=1)", "required(max=1)")) {
            assertEquals(List.of(new ErrorItem("x", null, Map.of(), message)), ErrorCatalog.describe("x: " + message));
        }
    }

    @Test
    void theResponseCarriesTheCodesAndTheirTextInEnglish() {
        var response = ApiResponse.error("Validation error", "name: required; notes: maxCharacters(max=500)");
        assertEquals("name: Required; notes: " + response.errors().getLast().message(), response.data());
        assertEquals(List.of("required", "maxCharacters"), response.errors().stream().map(ErrorItem::code).toList());
        assertNull(ApiResponse.success("ok", "required").errors());
        assertNull(ApiResponse.error("The request could not be processed", null).errors());
        var limited = ApiResponse.error("rateLimited", null);
        assertEquals("rateLimited", limited.errors().getFirst().code());
        assertEquals(limited.errors().getFirst().message(), limited.message());
    }
}
