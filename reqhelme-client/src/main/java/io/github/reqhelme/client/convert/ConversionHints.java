package io.github.reqhelme.client.convert;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable, converter-specific hints (e.g. a JSON view). Unknown hints are ignored by converters.
 */
public final class ConversionHints {

    private static final ConversionHints EMPTY = new ConversionHints(Map.of());

    private final Map<String, Object> hints;

    private ConversionHints(Map<String, Object> hints) {
        this.hints = hints;
    }

    public static ConversionHints empty() {
        return EMPTY;
    }

    public static ConversionHints of(Map<String, Object> hints) {
        return hints.isEmpty() ? EMPTY : new ConversionHints(Collections.unmodifiableMap(new LinkedHashMap<>(hints)));
    }

    public Object get(String key) {
        return hints.get(key);
    }

    public <T> T get(String key, Class<T> type) {
        Object value = hints.get(key);
        return type.isInstance(value) ? type.cast(value) : null;
    }

    public boolean isEmpty() {
        return hints.isEmpty();
    }

    public Map<String, Object> asMap() {
        return hints;
    }

    @Override
    public String toString() {
        return "ConversionHints" + hints.keySet();
    }
}
