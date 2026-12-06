package io.github.reqhelme.jackson;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.BodyConverter;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Builder customizers for selecting Jackson mappers.
 *
 * <pre>{@code
 * ReqHelmeClient client = ReqHelmeClient.builder()
 *     .apply(ReqHelmeJackson.jsonMapper(customerMapper))
 *     .build();
 *
 * client.post().uri("/payments")
 *     .requestConverter(JacksonJsonConverter.of(paymentRequestMapper))
 *     .responseConverter(JacksonJsonConverter.of(paymentResponseMapper))
 *     .body(payment).retrieve().body(PaymentResponse.class);
 * }</pre>
 */
public final class ReqHelmeJackson {

    private ReqHelmeJackson() {
    }

    /** Replaces the default JSON converter of the client; other converters are kept. */
    public static UnaryOperator<ReqHelmeClient.Builder> jsonMapper(ObjectMapper mapper) {
        JacksonJsonConverter converter = JacksonJsonConverter.of(mapper);
        return builder -> builder.converters(converters -> replaceOrAppend(converters, converter));
    }

    /** JSON mapper used only for request bodies of the client. */
    public static UnaryOperator<ReqHelmeClient.Builder> requestJsonMapper(ObjectMapper mapper) {
        return builder -> builder.requestConverter(JacksonJsonConverter.of(mapper));
    }

    /** JSON mapper used only for response bodies of the client. */
    public static UnaryOperator<ReqHelmeClient.Builder> responseJsonMapper(ObjectMapper mapper) {
        return builder -> builder.responseConverter(JacksonJsonConverter.of(mapper));
    }

    private static void replaceOrAppend(List<BodyConverter> converters, JacksonJsonConverter converter) {
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof JacksonJsonConverter) {
                converters.set(i, converter);
                return;
            }
        }
        converters.add(converter);
    }
}
