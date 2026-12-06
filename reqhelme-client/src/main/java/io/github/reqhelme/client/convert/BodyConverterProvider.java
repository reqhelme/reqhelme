package io.github.reqhelme.client.convert;

/**
 * {@link java.util.ServiceLoader} hook through which optional modules (e.g. {@code reqhelme-jackson})
 * contribute default converters. Discovered converters are appended after the built-in
 * byte[]/String/form converters, ordered by {@link #order()}. Discovery can be disabled per client.
 */
public interface BodyConverterProvider {

    /** Lower values come first. */
    default int order() {
        return 0;
    }

    /** Creates the converter. Called once per process; the result must be thread-safe. */
    BodyConverter create();
}
