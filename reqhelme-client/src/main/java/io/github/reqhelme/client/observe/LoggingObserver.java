package io.github.reqhelme.client.observe;

import java.util.Objects;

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

    @Override
    public boolean wantsHeaders() {
        return options.detail() == LoggingOptions.Detail.HEADERS;
    }

    @Override
    public void onComplete(RequestSummary summary) {
        boolean failed = summary.outcome() != RequestSummary.Outcome.SUCCESS;
        if (!failed && options.slowThreshold() != null && summary.elapsed().compareTo(options.slowThreshold()) < 0) {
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
