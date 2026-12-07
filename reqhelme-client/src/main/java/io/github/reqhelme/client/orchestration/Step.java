package io.github.reqhelme.client.orchestration;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * One unit of work in a {@link Parallel} group, and the typed key for reading its result from
 * {@link ParallelResult}. Immutable; the same step can be used in many runs.
 *
 * @param <T> result type
 */
public final class Step<T> {

    private final String name;
    private final boolean required;
    private final Supplier<? extends T> work;

    private Step(String name, boolean required, Supplier<? extends T> work) {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        this.name = name;
        this.required = required;
        this.work = Objects.requireNonNull(work, "work");
    }

    /** The group fails if this step fails; with fail-fast the other steps are cancelled. */
    public static <T> Step<T> required(String name, Supplier<? extends T> work) {
        return new Step<>(name, true, work);
    }

    /** A failure is recorded in the result but does not fail or cancel the group. */
    public static <T> Step<T> optional(String name, Supplier<? extends T> work) {
        return new Step<>(name, false, work);
    }

    public String name() {
        return name;
    }

    public boolean isRequired() {
        return required;
    }

    T call() {
        return work.get();
    }

    @Override
    public String toString() {
        return (required ? "required " : "optional ") + name;
    }
}
