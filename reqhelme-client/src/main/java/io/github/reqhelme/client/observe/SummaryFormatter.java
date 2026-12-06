package io.github.reqhelme.client.observe;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.core.ExecutionPhase;

import java.time.Duration;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/** Renders {@link RequestSummary} in the built-in {@link LogFormat}s. Stateless and thread-safe. */
public final class SummaryFormatter {

    private SummaryFormatter() {
    }

    public static String format(RequestSummary summary, LogFormat format) {
        return switch (format) {
            case TABLE -> table(summary);
            case TREE -> tree(summary);
            case COMPACT -> compact(summary);
            case JSON -> json(summary, false);
            case PRETTY_JSON -> json(summary, true);
        };
    }

    static String compact(RequestSummary s) {
        StringBuilder sb = new StringBuilder(160);
        sb.append("reqhelme ").append(s.requestId()).append(' ').append(s.method()).append(' ').append(s.uri())
                .append(' ').append(s.status() < 0 ? "-" : Integer.toString(s.status())).append(' ').append(s.outcome())
                .append(' ').append(millis(s.elapsed())).append("ms");
        if (s.attempts() > 1) {
            sb.append(" attempts=").append(s.attempts());
        }
        if (s.source() != RequestSummary.Source.NETWORK) {
            sb.append(" source=").append(s.source());
        }
        if (!s.phases().isEmpty()) {
            sb.append(" [");
            Iterator<Map.Entry<ExecutionPhase, Duration>> it = s.phases().entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ExecutionPhase, Duration> e = it.next();
                sb.append(shortName(e.getKey())).append('=').append(millis(e.getValue())).append("ms");
                if (it.hasNext()) {
                    sb.append(' ');
                }
            }
            sb.append(']');
        }
        if (s.failure() != null) {
            sb.append(" error=").append(s.failure().type());
        }
        return sb.toString();
    }

    static String table(RequestSummary s) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("reqhelme ").append(s.requestId());
        if (s.clientName() != null) {
            sb.append(" client=").append(s.clientName());
        }
        if (s.resourceGroup() != null) {
            sb.append(" group=").append(s.resourceGroup());
        }
        sb.append('\n').append("  ").append(s.method()).append(' ').append(s.uri()).append("  -> ")
                .append(s.status() < 0 ? "no response" : Integer.toString(s.status())).append("  ").append(s.outcome())
                .append("  remote=").append(s.remoteOutcome()).append("  total ").append(millis(s.elapsed()))
                .append(" ms");
        if (s.attempts() > 1) {
            sb.append("  attempts ").append(s.attempts());
        }
        if (s.source() != RequestSummary.Source.NETWORK) {
            sb.append("  source ").append(s.source());
        }
        sb.append('\n');
        ExecutionPhase slowest = s.slowestPhase();
        sb.append(String.format(Locale.ROOT, "  %-16s %12s%n", "phase", "duration"));
        for (Map.Entry<ExecutionPhase, Duration> e : s.phases().entrySet()) {
            sb.append(String.format(Locale.ROOT, "  %-16s %9s ms%s%n", e.getKey(), millis(e.getValue()),
                    e.getKey() == slowest && s.phases().size() > 1 ? "   <- slowest" : ""));
        }
        appendFailureAndHeaders(sb, s, "  ");
        return sb.toString().stripTrailing();
    }

    static String tree(RequestSummary s) {
        StringBuilder sb = new StringBuilder(512);
        sb.append(s.method()).append(' ').append(s.uri()).append(" (").append(s.requestId()).append(", ")
                .append(millis(s.elapsed())).append(" ms, ").append(s.outcome()).append(")\n");
        Iterator<Map.Entry<ExecutionPhase, Duration>> it = s.phases().entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ExecutionPhase, Duration> e = it.next();
            sb.append(it.hasNext() ? "├─ " : "└─ ").append(e.getKey()).append(' ').append(millis(e.getValue()))
                    .append(" ms\n");
        }
        appendFailureAndHeaders(sb, s, "   ");
        return sb.toString().stripTrailing();
    }

    private static void appendFailureAndHeaders(StringBuilder sb, RequestSummary s, String indent) {
        if (s.failure() != null) {
            sb.append(indent).append("error: ").append(s.failure().type());
            if (s.failure().message() != null) {
                sb.append(": ").append(s.failure().message());
            }
            sb.append('\n');
        }
        appendHeaders(sb, "request headers", s.requestHeaders(), indent);
        appendHeaders(sb, "response headers", s.responseHeaders(), indent);
    }

    private static void appendHeaders(StringBuilder sb, String label, HttpHeaders headers, String indent) {
        if (headers == null || headers.isEmpty()) {
            return;
        }
        sb.append(indent).append(label).append(":\n");
        headers.forEach((name, values) -> sb.append(indent).append("  ").append(name).append(": ")
                .append(String.join(", ", values)).append('\n'));
    }

    static String json(RequestSummary s, boolean pretty) {
        Json j = new Json(pretty);
        j.open();
        j.field("requestId", s.requestId());
        j.field("client", s.clientName());
        j.field("resourceGroup", s.resourceGroup());
        j.field("method", s.method().name());
        j.field("uri", s.uri());
        j.field("uriTemplate", s.uriTemplate());
        j.number("status", s.status() < 0 ? null : s.status());
        j.field("outcome", s.outcome().name());
        j.field("remoteOutcome", s.remoteOutcome().name());
        j.field("startedAt", s.startedAt().toString());
        j.raw("elapsedMs", millis(s.elapsed()));
        j.number("attempts", s.attempts());
        j.field("source", s.source().name());
        j.key("phasesMs");
        j.open();
        for (Map.Entry<ExecutionPhase, Duration> e : s.phases().entrySet()) {
            j.raw(e.getKey().name(), millis(e.getValue()));
        }
        j.close();
        if (s.failure() != null) {
            j.key("error");
            j.open();
            j.field("type", s.failure().type());
            j.field("message", s.failure().message());
            j.close();
        }
        headers(j, "requestHeaders", s.requestHeaders());
        headers(j, "responseHeaders", s.responseHeaders());
        j.close();
        return j.toString();
    }

    private static void headers(Json j, String name, HttpHeaders headers) {
        if (headers == null) {
            return;
        }
        j.key(name);
        j.open();
        headers.forEach((header, values) -> j.field(header, String.join(", ", values)));
        j.close();
    }

    private static String millis(Duration duration) {
        return String.format(Locale.ROOT, "%.1f", duration.toNanos() / 1_000_000.0);
    }

    private static String shortName(ExecutionPhase phase) {
        return switch (phase) {
            case QUEUED -> "queue";
            case ADMISSION -> "admit";
            case PREPARE -> "prep";
            case SERIALIZE -> "ser";
            case AWAIT_RESPONSE -> "await";
            case READ_BODY -> "read";
            case COMPLETED -> "done";
        };
    }

    /** Minimal JSON writer with full string escaping. */
    private static final class Json {
        private final StringBuilder sb = new StringBuilder(256);
        private final boolean pretty;
        private int depth;
        private boolean first = true;

        Json(boolean pretty) {
            this.pretty = pretty;
        }

        void open() {
            sb.append('{');
            depth++;
            first = true;
        }

        void close() {
            depth--;
            if (pretty && !first) {
                newline();
            }
            sb.append('}');
            first = false;
        }

        void key(String name) {
            if (!first) {
                sb.append(',');
            }
            if (pretty) {
                newline();
            }
            string(name);
            sb.append(pretty ? ": " : ":");
            first = false;
        }

        void field(String name, String value) {
            if (value == null) {
                return;
            }
            key(name);
            string(value);
        }

        void number(String name, Integer value) {
            if (value == null) {
                return;
            }
            key(name);
            sb.append(value);
        }

        void raw(String name, String value) {
            key(name);
            sb.append(value);
        }

        private void newline() {
            sb.append('\n');
            sb.append("  ".repeat(Math.max(0, depth)));
        }

        private void string(String value) {
            sb.append('"');
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20 || c == '<' || c == '>' || c == '&' || c == 0x2028 || c == 0x2029) {
                            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
            sb.append('"');
        }

        @Override
        public String toString() {
            return sb.toString();
        }
    }
}
