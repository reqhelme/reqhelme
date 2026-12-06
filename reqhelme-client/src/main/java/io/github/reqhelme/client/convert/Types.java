package io.github.reqhelme.client.convert;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;

/** Reflection helpers for converters. */
public final class Types {

    private Types() {
    }

    /** The raw class of a type ({@code Object.class} when it cannot be determined). */
    public static Class<?> rawClass(Type type) {
        return switch (type) {
            case Class<?> c -> c;
            case ParameterizedType p -> rawClass(p.getRawType());
            case GenericArrayType g -> rawClass(g.getGenericComponentType()).arrayType();
            case WildcardType w -> w.getUpperBounds().length > 0 ? rawClass(w.getUpperBounds()[0]) : Object.class;
            case TypeVariable<?> v -> v.getBounds().length > 0 ? rawClass(v.getBounds()[0]) : Object.class;
            case null, default -> Object.class;
        };
    }

    /** Whether {@code type} is exactly the given class (not a subtype, not parameterized). */
    public static boolean is(Type type, Class<?> clazz) {
        return type == clazz;
    }
}
