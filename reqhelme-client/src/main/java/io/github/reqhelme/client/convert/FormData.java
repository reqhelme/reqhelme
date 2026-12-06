package io.github.reqhelme.client.convert;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Ordered multi-value form fields for {@code application/x-www-form-urlencoded}. Mutable, not thread-safe. */
public final class FormData {

    private final Map<String, List<String>> fields = new LinkedHashMap<>();

    public static FormData create() {
        return new FormData();
    }

    /** Convenience: {@code FormData.of("a", "1", "b", "2")}. */
    public static FormData of(String... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("Expected name/value pairs");
        }
        FormData form = new FormData();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            form.add(namesAndValues[i], namesAndValues[i + 1]);
        }
        return form;
    }

    public FormData add(String name, String value) {
        fields.computeIfAbsent(Objects.requireNonNull(name, "name"), k -> new ArrayList<>(1))
                .add(Objects.requireNonNull(value, "value"));
        return this;
    }

    public FormData set(String name, String value) {
        List<String> values = new ArrayList<>(1);
        values.add(Objects.requireNonNull(value, "value"));
        fields.put(Objects.requireNonNull(name, "name"), values);
        return this;
    }

    public FormData remove(String name) {
        fields.remove(name);
        return this;
    }

    public List<String> get(String name) {
        List<String> values = fields.get(name);
        return values == null ? List.of() : Collections.unmodifiableList(values);
    }

    public String getFirst(String name) {
        List<String> values = fields.get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    /** Unmodifiable view. */
    public Map<String, List<String>> asMap() {
        return Collections.unmodifiableMap(fields);
    }

    public boolean isEmpty() {
        return fields.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof FormData other && fields.equals(other.fields));
    }

    @Override
    public int hashCode() {
        return fields.hashCode();
    }

    /** Field names only; values may be sensitive. */
    @Override
    public String toString() {
        return "FormData" + fields.keySet();
    }
}
