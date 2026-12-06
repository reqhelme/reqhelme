package io.github.reqhelme.client;

import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.error.ExceptionMapper;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.resilience.RetryPolicy;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Immutable, thread-safe set of request settings bound to a client. Every method returns a new
 * template; the original is unchanged, so one template can be shared and specialized concurrently.
 * The verb methods start a fresh single-use request spec with the template's settings applied.
 *
 * <pre>{@code
 * RequestTemplate tenant = client.template().header("X-Tenant", tenantId).timeout(Duration.ofSeconds(2));
 * Customer c = tenant.get().uri("/customers/{id}", id).retrieve().body(Customer.class);
 * }</pre>
 *
 * <p>Values are captured by reference: attribute values and converters must themselves be
 * immutable or thread-safe.
 */
public interface RequestTemplate {

    RequestTemplate header(String name, String... values);

    RequestTemplate removeHeader(String name);

    RequestTemplate accept(MediaType... mediaTypes);

    RequestTemplate cookie(String name, String value);

    RequestTemplate attribute(String name, Object value);

    RequestTemplate apiVersion(Object version);

    RequestTemplate timeout(Duration timeout);

    RequestTemplate executor(Executor executor);

    RequestTemplate resourceGroup(String name);

    RequestTemplate logging(LoggingOptions options);

    RequestTemplate retry(RetryPolicy policy);

    RequestTemplate auth(AuthProvider provider);

    RequestTemplate cachePartition(String partition);

    RequestTemplate recoveryBudget(Duration budget);

    /** Converter consulted first in both directions. */
    RequestTemplate converter(BodyConverter converter);

    RequestTemplate requestConverter(BodyConverter converter);

    RequestTemplate responseConverter(BodyConverter converter);

    <E extends Throwable> RequestTemplate exceptionHandler(Class<E> type, ExceptionMapper<? super E> mapper);

    /** Any other customization; applied to each new spec created from this template. */
    RequestTemplate customize(Consumer<ReqHelmeClient.RequestBodySpec> customizer);

    ReqHelmeClient.RequestHeadersUriSpec<?> get();

    ReqHelmeClient.RequestHeadersUriSpec<?> head();

    ReqHelmeClient.RequestHeadersUriSpec<?> delete();

    ReqHelmeClient.RequestHeadersUriSpec<?> options();

    ReqHelmeClient.RequestBodyUriSpec post();

    ReqHelmeClient.RequestBodyUriSpec put();

    ReqHelmeClient.RequestBodyUriSpec patch();

    ReqHelmeClient.RequestBodyUriSpec method(HttpMethod method);
}
