package com.sanigest.gateway.openapi;

import com.google.protobuf.ProtocolMessageEnum;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The values a field of a response can have; in a list, each of its elements. */
@Documented
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface AllowedValues {

    /** Those of a contract enum, without its prefix ({@code CUSTOMER_TYPE_INDIVIDUAL} is {@code INDIVIDUAL}). */
    Class<? extends ProtocolMessageEnum> of() default ProtocolMessageEnum.class;

    /** Those the contract carries as text or as a number. */
    String[] value() default {};
}
