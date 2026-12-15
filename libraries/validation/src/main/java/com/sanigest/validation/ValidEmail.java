package com.sanigest.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.*;

/** Validates the format of an email address with a domain containing a dot. */
@Documented
@Constraint(validatedBy = {})
@Email
@Pattern(regexp = "(?:\\s*|[^\\s@]+@[^\\s@.]+(?:\\.[^\\s@.]+)+)")
@jakarta.validation.ReportAsSingleViolation
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidEmail {
    String message() default "Debe ser un correo electr\u00f3nico v\u00e1lido";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
