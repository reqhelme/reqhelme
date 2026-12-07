package io.github.reqhelme.client.observe;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/** Writes request summaries according to {@link LoggingOptions}. */
public final class LoggingObserver implements RequestObserver {

    /** Logger category for request summaries; route it with your logging framework. */
    public static final String LOGGER_NAME = "io.github.reqhelme.http";

    private static final System.Logger LOG = System.getLogger(LOGGER_NAME);

    private final LoggingOptions options;

    public LoggingObserver(LoggingOptions options) {
        this.options = Objects.requireNonNull(options, "options");
    }

    public LoggingOptions options() {
        return options;
    }

    /** The redactor for headers this observer logs. */
    public Redactor redactor() {
        return options.redactor();
    }

    /** At or above the slow threshold; without one, nothing counts as slow. */
    private boolean slow(RequestSummary summary) {
        return options.slowThreshold() != null && summary.elapsed().compareTo(options.slowThreshold()) >= 0;
    }

    /** Fast successes: none when a slow threshold is set, otherwise the configured share. */
    private boolean sampled() {
        if (options.slowThreshold() != null) {
            return false;
        }
        double rate = options.successSampleRate();
        return rate >= 1.0 || rate > 0.0 && ThreadLocalRandom.current().nextDouble() < rate;
    }

    @Override
    public boolean wantsHeaders() {
        return options.detail() == LoggingOptions.Detail.HEADERS;
    }

    @Override
    public void onComplete(RequestSummary summary) {
        boolean failed = summary.outcome() != RequestSummary.Outcome.SUCCESS;
        if (!failed && !slow(summary) && !sampled()) {
            return;
        }
        System.Logger.Level level = failed ? System.Logger.Level.WARNING : System.Logger.Level.INFO;
        if (options.sink() == null && !LOG.isLoggable(level)) {
            return;
        }
        String line = SummaryFormatter.format(summary, options.format());
        if (options.sink() != null) {
            options.sink().accept(line);
        } else {
            LOG.log(level, line);
        }
    }
}
