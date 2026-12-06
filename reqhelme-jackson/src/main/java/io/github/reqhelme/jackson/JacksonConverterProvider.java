package io.github.reqhelme.jackson;

import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.convert.BodyConverterProvider;

/** Registers the default Jackson JSON converter through {@link java.util.ServiceLoader}. */
public final class JacksonConverterProvider implements BodyConverterProvider {

    @Override
    public BodyConverter create() {
        return JacksonJsonConverter.createDefault();
    }
}
