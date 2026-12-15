package com.sanigest.validation;

import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ValidationErrorsTest {
    enum Tipo { UNO, DOS }
    record Request(@NotBlank(message = "Es obligatorio") @Pattern(regexp = "[0-9]+", message = "Formato incorrecto") String codigo,
                   @NotNull(message = "Es obligatorio") Tipo tipo,
                   @NotBlank(message = "Es obligatorio") String nombre) {}

    @Test void collectsRequiredAndInvalidEnumWithoutDuplicateMessages() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var errors = new ValidationErrors();
            var type = errors.parseEnum(Tipo.class, "INCORRECTO", "tipo");
            errors.validate(factory.getValidator(), new Request("", type, ""));
            assertTrue(errors.hasErrors());
            assertEquals("codigo: Es obligatorio; nombre: Es obligatorio; tipo: valor inv\u00e1lido. Valores permitidos: [UNO, DOS]", errors.details());
        }
    }

    @Test void missingEnumAndIgnoredFieldAreHandled() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var errors = new ValidationErrors();
            var type = errors.parseEnum(Tipo.class, "", "tipo");
            errors.validate(factory.getValidator(), new Request("12", type, ""), "nombre");
            assertEquals("tipo: Es obligatorio", errors.details());
            var valid = new ValidationErrors();
            valid.validate(factory.getValidator(), new Request("12", valid.parseEnum(Tipo.class, "UNO", "tipo"), "Nombre"));
            assertFalse(valid.hasErrors());
        }
    }
    record Contact(@NotBlank(message = "Es obligatorio") @ValidEmail String email,
                   @NotBlank(message = "Es obligatorio") @ValidCurrency String currency) {}

    @Test void validatesEmailAndCurrencyFormats() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(new Contact("persona+ventas@ejemplo.com", "DOP")).isEmpty());
            assertTrue(validator.validate(new Contact("persona@ejemplo.org", "USD")).isEmpty());
            for (var email : new String[] {"persona", "persona@ejemplo", "@ejemplo.com", "a b@ejemplo.com"}) {
                assertFalse(validator.validate(new Contact(email, "DOP")).isEmpty(), email);
            }
            for (var currency : new String[] {"ZZZ", "dop", "DO", "123"}) {
                assertFalse(validator.validate(new Contact("persona@ejemplo.com", currency)).isEmpty(), currency);
            }
            var errors = new ValidationErrors();
            errors.validate(validator, new Contact("", ""));
            assertEquals("currency: Es obligatorio; email: Es obligatorio", errors.details());
        }
    }
}
