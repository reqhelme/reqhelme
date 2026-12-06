package io.reqhelme.jackson;

import io.reqhelme.client.convert.BodyConverter;
import io.reqhelme.client.convert.BodyConverterProvider;

/** Registers the default Jackson JSON converter through {@link java.util.ServiceLoader}. */
public final class JacksonConverterProvider implements BodyConverterProvider {

    @Override
    public BodyConverter create() {
        return JacksonJsonConverter.createDefault();
    }
}
