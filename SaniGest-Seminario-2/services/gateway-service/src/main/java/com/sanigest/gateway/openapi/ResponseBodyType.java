package com.sanigest.gateway.openapi;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * What an endpoint returns in {@code data} when it succeeds. The signature cannot say it, because an error has the same
 * type. {@code openapi.json} is generated from it, and every controller test checks the real responses against it.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ResponseBodyType {

    /** {@code Void.class}: {@code data} is {@code null}. */
    Class<?> value();

    /** What contains several of them: {@code List.class} or a generic page. */
    Class<?> in() default Void.class;

    /** {@code data} can also be {@code null}. */
    boolean nullable() default false;
}
