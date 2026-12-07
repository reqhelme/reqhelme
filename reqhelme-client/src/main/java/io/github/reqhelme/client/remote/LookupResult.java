package io.github.reqhelme.client.remote;

import java.util.Objects;

/**
 * What a reconciliation lookup found out about an operation whose outcome was unknown.
 *
 * @param <T> result type
 */
public final class LookupResult<T> {

    /** Whether the operation took effect on the server. */
    public enum Kind {
        /** It did; the value is its result. */
        FOUND,
        /** It definitely did not. Only report this when the server's answer is authoritative. */
        ABSENT,
        /** Still cannot tell (for example the lookup index lags). */
        UNKNOWN
    }

    private static final LookupResult<?> ABSENT = new LookupResult<>(Kind.ABSENT, null);
    private static final LookupResult<?> UNKNOWN = new LookupResult<>(Kind.UNKNOWN, null);

    private final Kind kind;
    private final T value;

    private LookupResult(Kind kind, T value) {
        this.kind = kind;
        this.value = value;
    }

    public static <T> LookupResult<T> found(T value) {
        return new LookupResult<>(Kind.FOUND, Objects.requireNonNull(value, "value"));
    }

    @SuppressWarnings("unchecked")
    public static <T> LookupResult<T> absent() {
        return (LookupResult<T>) ABSENT;
    }

    @SuppressWarnings("unchecked")
    public static <T> LookupResult<T> unknown() {
        return (LookupResult<T>) UNKNOWN;
    }

    public Kind kind() {
        return kind;
    }

    /** The found result; {@code null} unless {@link Kind#FOUND}. */
    public T value() {
        return value;
    }

    @Override
    public String toString() {
        return "LookupResult[" + kind + "]";
    }
}
