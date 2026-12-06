package io.github.reqhelme.test;

import java.util.List;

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
}
