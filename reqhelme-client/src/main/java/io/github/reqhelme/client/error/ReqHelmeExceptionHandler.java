package io.github.reqhelme.client.error;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Exception mapping method inside a {@link ReqHelmeAdvice} class. Supported signatures:
 * {@code RuntimeException m(E)} and {@code RuntimeException m(E, RequestContext)}. When
 * {@link #value()} is empty, the type of the first parameter is used.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ReqHelmeExceptionHandler {

    Class<? extends Throwable>[] value() default {};
}
