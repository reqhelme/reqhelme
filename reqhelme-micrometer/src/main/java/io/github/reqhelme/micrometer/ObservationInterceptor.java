package io.github.reqhelme.micrometer;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.RequestReplySenderContext;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

/**
 * Micrometer Observation for each exchange (equivalent of RestClient's {@code observationRegistry}).
 * With Micrometer Tracing on the classpath this creates client spans and injects trace headers such
 * as {@code traceparent}; with a meter handler it records {@code http.client.requests}.
 *
 * <p>Key values follow Spring's HTTP client conventions so existing dashboards keep working:
 * {@code method}, {@code uri} (template or {@code none}), {@code status}, {@code outcome},
 * {@code client.name} (host) and {@code exception}. Register it as the first interceptor so the
 * observation covers the whole exchange, including retries and redirects.
 */
public final class ObservationInterceptor implements ClientInterceptor {

    public static final String DEFAULT_NAME = "http.client.requests";

    private final ObservationRegistry registry;
    private final String name;

    private ObservationInterceptor(ObservationRegistry registry, String name) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.name = Objects.requireNonNull(name, "name");
    }

    public static ObservationInterceptor create(ObservationRegistry registry) {
        return new ObservationInterceptor(registry, DEFAULT_NAME);
    }

    public static ObservationInterceptor create(ObservationRegistry registry, String observationName) {
        return new ObservationInterceptor(registry, observationName);
    }

    @Override
    @SuppressWarnings("try")
    public ClientResponse intercept(ClientRequest request, Chain chain) throws IOException {
        if (registry.isNoop()) {
            return chain.proceed(request);
        }
        ClientRequest.Builder carrier = request.mutate();
        RequestReplySenderContext<ClientRequest.Builder, ClientResponse> context =
                new RequestReplySenderContext<>((builder, key, value) -> {
                    if (builder != null) {
                        builder.headers().set(key, value);
                    }
                });
        context.setCarrier(carrier);
        String host = request.uri().getHost();
        context.setRemoteServiceAddress(request.uri().getScheme() + "://" + request.uri().getRawAuthority());

        Object template = request.attributes().get(ClientRequest.URI_TEMPLATE_ATTRIBUTE);
        Observation observation = Observation.createNotStarted(name, () -> context, registry)
                .contextualName("http " + request.method().name().toLowerCase(Locale.ROOT))
                .lowCardinalityKeyValue("method", request.method().name())
                .lowCardinalityKeyValue("uri", template == null ? "none" : template.toString())
                .lowCardinalityKeyValue("client.name", host == null ? "none" : host)
                .start();
        try (Observation.Scope ignored = observation.openScope()) {
            ClientResponse response = chain.proceed(carrier.build());
            int status = response.status().value();
            context.setResponse(response);
            observation.lowCardinalityKeyValue("status", Integer.toString(status))
                    .lowCardinalityKeyValue("outcome", outcome(status))
                    .lowCardinalityKeyValue("exception", "none");
            return response;
        } catch (IOException | RuntimeException | Error e) {
            observation.lowCardinalityKeyValue("status", "CLIENT_ERROR")
                    .lowCardinalityKeyValue("outcome", "UNKNOWN")
                    .lowCardinalityKeyValue("exception", e.getClass().getSimpleName())
                    .error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    private static String outcome(int status) {
        return switch (status / 100) {
            case 1 -> "INFORMATIONAL";
            case 2 -> "SUCCESS";
            case 3 -> "REDIRECTION";
            case 4 -> "CLIENT_ERROR";
            case 5 -> "SERVER_ERROR";
            default -> "UNKNOWN";
        };
    }
}
