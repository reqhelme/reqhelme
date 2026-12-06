package io.github.reqhelme.client.convert;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Objects;

/**
 * Captures a full generic type, e.g. {@code new TypeRef<List<Customer>>() {}}. Equivalent of
 * Spring's {@code ParameterizedTypeReference}; the Spring adapter converts between the two.
 *
 * @param <T> the captured type
 */
public abstract class TypeRef<T> {

    private final Type type;

    protected TypeRef() {
        Type superclass = getClass().getGenericSuperclass();
        if (!(superclass instanceof ParameterizedType parameterized)) {
            throw new IllegalStateException("TypeRef must be created with a type argument, e.g. new TypeRef<List<X>>() {}");
        }
        this.type = parameterized.getActualTypeArguments()[0];
    }

    private TypeRef(Type type) {
        this.type = Objects.requireNonNull(type, "type");
    }

    /** Wraps an existing reflective type. */
    public static <T> TypeRef<T> of(Type type) {
        return new TypeRef<>(type) { };
    }

    public final Type getType() {
        return type;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof TypeRef<?> other && type.equals(other.type));
    }

    @Override
    public int hashCode() {
        return type.hashCode();
    }

    @Override
    public String toString() {
        return "TypeRef<" + type.getTypeName() + ">";
    }
}
