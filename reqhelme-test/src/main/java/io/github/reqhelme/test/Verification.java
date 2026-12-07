package io.github.reqhelme.test;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** Assertions on recorded requests; failures throw {@link AssertionError} with what was received. */
public final class Verification {

    private final String description;
    private final List<RecordedRequest> matching;

    Verification(String description, List<RecordedRequest> matching) {
        this.description = description;
        this.matching = matching;
    }

    public Verification times(int expected) {
        if (matching.size() != expected) {
            throw new AssertionError("Expected " + expected + " x " + description + " but got " + matching.size());
        }
        return this;
    }

    public Verification never() {
        return times(0);
    }

    public Verification atLeast(int minimum) {
        if (matching.size() < minimum) {
            throw new AssertionError("Expected at least " + minimum + " x " + description + " but got "
                    + matching.size());
        }
        return this;
    }

    public List<RecordedRequest> requests() {
        return matching;
    }

    /** Narrows to requests carrying this header value (name case-insensitive). */
    public Verification withHeader(String name, String value) {
        Objects.requireNonNull(name, "name");
        return filter(name + ": " + value, r -> r.headers().get(name).contains(value));
    }

    /** Narrows to requests without this header. */
    public Verification withoutHeader(String name) {
        Objects.requireNonNull(name, "name");
        return filter("no " + name, r -> r.headers().get(name).isEmpty());
    }

    /** Narrows to requests with this query parameter value. */
    public Verification withQueryParam(String name, String value) {
        Objects.requireNonNull(name, "name");
        return filter(name + "=" + value, r -> QueryString.values(r.uri(), name).contains(value));
    }

    /** Narrows to requests whose body, read as UTF-8, contains {@code text}. */
    public Verification withBodyContaining(String text) {
        Objects.requireNonNull(text, "text");
        return filter("body containing \"" + text + "\"", r -> r.bodyAsString().contains(text));
    }

    /** Narrows to requests whose UTF-8 body matches {@code condition}. */
    public Verification withBody(Predicate<String> condition) {
        Objects.requireNonNull(condition, "condition");
        return filter("body matching condition", r -> condition.test(r.bodyAsString()));
    }

    private Verification filter(String what, Predicate<RecordedRequest> condition) {
        return new Verification(description + " with " + what, matching.stream().filter(condition).toList());
    }
}
