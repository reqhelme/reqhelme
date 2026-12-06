package io.github.reqhelme.client.error;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class whose {@link ReqHelmeExceptionHandler} methods map request failures.
 * Without attributes the advice is global. {@code hosts} restricts it to target hosts
 * ({@code api.example.com}, {@code *.example.com} or an origin such as
 * {@code https://api.example.com:8443}); {@code clients} restricts it to named clients.
 * Hosts and clients cannot be combined in one advice.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ReqHelmeAdvice {

    String[] hosts() default {};

    String[] clients() default {};
}
