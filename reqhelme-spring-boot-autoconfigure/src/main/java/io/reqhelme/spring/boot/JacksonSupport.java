package io.reqhelme.spring.boot;

import io.reqhelme.client.ReqHelmeClient;
import io.reqhelme.jackson.ReqHelmeJackson;
import tools.jackson.databind.ObjectMapper;

/** Isolates Jackson types so the module loads without Jackson on the classpath. */
final class JacksonSupport {

    private JacksonSupport() {
    }

    static Class<?> mapperType() {
        return ObjectMapper.class;
    }

    static ReqHelmeClient.Builder useMapper(ReqHelmeClient.Builder builder, Object mapper) {
        return builder.apply(ReqHelmeJackson.jsonMapper((ObjectMapper) mapper));
    }
}
