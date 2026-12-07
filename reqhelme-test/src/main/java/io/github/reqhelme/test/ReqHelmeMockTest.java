package io.github.reqhelme.test;

import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives every test method its own {@link MockHttp} (and, when asked for, a {@link MockServer}) as a
 * parameter, isolated from other tests, and fails the test if any request matched no stub.
 *
 * <pre>{@code
 * @ReqHelmeMockTest
 * class OrdersClientTest {
 *     @Test
 *     void readsOrder(MockHttp mock) {
 *         mock.on(HttpMethod.GET, "/orders/7").respond(MockResponse.json(200, "{\"id\":7}"));
 *         ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl("http://orders").build();
 *         ...
 *     }
 *
 *     @Test
 *     void overRealSockets(MockServer server) {
 *         server.mock().on(HttpMethod.GET, "/ping").respond(MockResponse.text(200, "pong"));
 *         ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl());
 *         ...
 *     }
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@ExtendWith(MockHttpExtension.class)
public @interface ReqHelmeMockTest {

    /** Whether a request without a matching stub fails the test after it ran (default {@code true}). */
    boolean failOnUnmatched() default true;
}
