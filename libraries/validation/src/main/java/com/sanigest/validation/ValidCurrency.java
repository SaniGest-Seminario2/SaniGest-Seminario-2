package com.sanigest.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.*;

/** Validates uppercase ISO 4217 currency codes recognized by Java. */
@Documented
@Constraint(validatedBy = CurrencyValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidCurrency {
    String message() default "Debe ser un c\u00f3digo de moneda v\u00e1lido de tres letras may\u00fasculas, por ejemplo DOP";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
