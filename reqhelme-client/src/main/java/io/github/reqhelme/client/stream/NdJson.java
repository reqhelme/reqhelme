package io.github.reqhelme.client.stream;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.http.MediaType;

import java.util.Objects;
import java.util.function.Function;

/**
 * Reads newline-delimited JSON ({@code application/x-ndjson}, also JSON Lines) one value per line.
 * Blank lines are skipped. The decoder turns one line into a value, for example
 * {@code line -> jsonMapper.readValue(line, Price.class)}; a decoder failure ends the stream with
 * {@link StreamFormatException}.
 */
public final class NdJson {

    private NdJson() {
    }

    public static <T> EventStream<T> open(ReqHelmeClient.RequestHeadersSpec<?> request,
                                          Function<String, ? extends T> decoder) {
        return open(request, decoder, StreamLimits.DEFAULTS);
    }

    public static <T> EventStream<T> open(ReqHelmeClient.RequestHeadersSpec<?> request,
                                          Function<String, ? extends T> decoder, StreamLimits limits) {
        Objects.requireNonNull(decoder, "decoder");
        return Streams.open(request, limits, MediaType.APPLICATION_NDJSON, (clientRequest, response) ->
                new EventStream<T>(clientRequest, response, limits, reader -> {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) {
                            continue;
                        }
                        T value;
                        try {
                            value = decoder.apply(line);
                        } catch (RuntimeException e) {
                            throw new StreamFormatException("Could not decode NDJSON line", e,
                                    clientRequest.requestId());
                        }
                        if (value == null) {
                            throw new StreamFormatException("NDJSON decoder returned null", null,
                                    clientRequest.requestId());
                        }
                        return value;
                    }
                    return null;
                }));
    }
}
