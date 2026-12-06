package io.github.reqhelme.client.observe;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Request logging settings. {@link #defaults()} gives a readable table per request with timings
 * and no headers or bodies. Bodies are never logged by ReqHelme.
 *
 * @param detail        what to include
 * @param format        output format
 * @param slowThreshold when set, successful requests faster than this are not logged
 * @param redactor      header masking (the built-in denylist always applies)
 * @param sink          where lines go; {@code null} means the {@code io.github.reqhelme.http} System.Logger
 *                      (INFO for success, WARNING for failures), which SLF4J/Log4j2 bridges pick up
 */
public record LoggingOptions(Detail detail, LogFormat format, Duration slowThreshold, Redactor redactor,
                             Consumer<String> sink) {

    /** Detail level. */
    public enum Detail {
        /** Method, URI, status, outcome, timings. */
        BASIC,
        /** BASIC plus redacted request and response headers. */
        HEADERS
    }

    public LoggingOptions {
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(format, "format");
        redactor = redactor == null ? Redactor.defaults() : redactor;
    }

    public static LoggingOptions defaults() {
        return new LoggingOptions(Detail.BASIC, LogFormat.TABLE, null, Redactor.defaults(), null);
    }

    public LoggingOptions detail(Detail value) {
        return new LoggingOptions(value, format, slowThreshold, redactor, sink);
    }

    public LoggingOptions format(LogFormat value) {
        return new LoggingOptions(detail, value, slowThreshold, redactor, sink);
    }

    public LoggingOptions slowThreshold(Duration value) {
        return new LoggingOptions(detail, format, value, redactor, sink);
    }

    public LoggingOptions redactor(Redactor value) {
        return new LoggingOptions(detail, format, slowThreshold, value, sink);
    }

    public LoggingOptions sink(Consumer<String> value) {
        return new LoggingOptions(detail, format, slowThreshold, redactor, value);
    }
}
