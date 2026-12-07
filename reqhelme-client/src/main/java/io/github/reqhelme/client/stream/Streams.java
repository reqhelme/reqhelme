package io.github.reqhelme.client.stream;

import io.github.reqhelme.client.ConvertibleResponse;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.MediaType;

import java.util.Objects;
import java.util.function.BiFunction;

/** Opens a request as an owned response stream. */
final class Streams {

    private Streams() {
    }

    static <T> EventStream<T> open(ReqHelmeClient.RequestHeadersSpec<?> request, StreamLimits limits,
                                   MediaType expected,
                                   BiFunction<ClientRequest, ConvertibleResponse, EventStream<T>> factory) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(limits, "limits");
        request.accept(expected);
        return request.exchange((clientRequest, response) -> {
            try {
                if (response.status().isError()) {
                    throw response.createException();
                }
                MediaType contentType = response.headers().getContentType();
                if (contentType != null && !contentType.withoutParameters().isCompatibleWith(expected)) {
                    throw new StreamFormatException("Expected " + expected + " but got "
                            + contentType.withoutParameters(), null, clientRequest.requestId());
                }
                return factory.apply(clientRequest, response);
            } catch (HttpStatusException | StreamFormatException e) {
                response.close();
                throw e;
            }
        }, false);
    }
}
