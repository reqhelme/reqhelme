package io.github.reqhelme.dashboard;

import io.github.reqhelme.client.observe.LogFormat;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.client.observe.SummaryFormatter;
import io.github.reqhelme.spring.boot.ReqHelmeProperties;

import java.util.List;
import java.util.Map;

/** Small JSON writer for dashboard responses; every string is escaped. */
final class DashboardJson {

    private DashboardJson() {
    }

    static String overview(DiagnosticsRecorder.Overview overview) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append('{');
        field(sb, "startedAt", overview.startedAt().toString()).append(',');
        field(sb, "now", overview.now().toString()).append(',');
        sb.append("\"retained\":").append(overview.retained()).append(',');
        sb.append("\"maxRetained\":").append(overview.maxRetained()).append(',');
        sb.append("\"dropped\":").append(overview.dropped()).append(',');
        sb.append("\"sampledOut\":").append(overview.sampledOut()).append(',');
        sb.append("\"successSampleRate\":").append(overview.successSampleRate()).append(',');
        sb.append("\"total\":");
        series(sb, overview.total());
        sb.append(",\"series\":[");
        List<DiagnosticsRecorder.SeriesView> all = overview.series();
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            series(sb, all.get(i));
        }
        return sb.append("]}").toString();
    }

    static String requests(List<RequestSummary> summaries, int page, int size) {
        StringBuilder sb = new StringBuilder(256 + summaries.size() * 300);
        sb.append("{\"page\":").append(page).append(",\"size\":").append(size).append(",\"items\":[");
        for (int i = 0; i < summaries.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(SummaryFormatter.format(summaries.get(i), LogFormat.JSON));
        }
        return sb.append("]}").toString();
    }

    static String request(RequestSummary summary) {
        return SummaryFormatter.format(summary, LogFormat.JSON);
    }

    /** Effective client settings without credentials, headers or bean references. */
    static String config(ReqHelmeProperties properties) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"defaults\":");
        client(sb, properties.getDefaults());
        sb.append(",\"clients\":{");
        int i = 0;
        for (Map.Entry<String, ReqHelmeProperties.Client> entry : properties.getClients().entrySet()) {
            if (i++ > 0) {
                sb.append(',');
            }
            string(sb, entry.getKey()).append(':');
            client(sb, entry.getValue());
        }
        return sb.append("}}").toString();
    }

    private static void client(StringBuilder sb, ReqHelmeProperties.Client c) {
        sb.append('{');
        boolean first = true;
        first = optional(sb, first, "baseUrl", c.getBaseUrl());
        first = optional(sb, first, "timeout", c.getTimeout());
        first = optional(sb, first, "connectTimeout", c.getConnectTimeout());
        first = optional(sb, first, "maxConcurrentRequests", c.getMaxConcurrentRequests());
        first = optional(sb, first, "retry", c.getRetry().getEnabled());
        first = optional(sb, first, "circuitBreaker", c.getCircuitBreaker().getEnabled());
        first = optional(sb, first, "verifyCertificates", c.getSsl().getVerifyCertificates());
        first = optional(sb, first, "verifyHostname", c.getSsl().getVerifyHostname());
        optional(sb, first, "authenticated", c.getAuth().getProvider() != null || c.getAuth().getBearerToken() != null
                || c.getAuth().getBasic().getUsername() != null || c.getAuth().getOauth2().getTokenUri() != null
                ? Boolean.TRUE : null);
        sb.append('}');
    }

    private static boolean optional(StringBuilder sb, boolean first, String name, Object value) {
        if (value == null) {
            return first;
        }
        if (!first) {
            sb.append(',');
        }
        field(sb, name, value.toString());
        return false;
    }

    private static void series(StringBuilder sb, DiagnosticsRecorder.SeriesView s) {
        sb.append('{');
        if (s.client() != null) {
            field(sb, "client", s.client()).append(',');
            field(sb, "endpoint", s.endpoint()).append(',');
        }
        sb.append("\"count\":").append(s.count())
                .append(",\"p50Ms\":").append(s.p50Millis())
                .append(",\"p95Ms\":").append(s.p95Millis())
                .append(",\"p99Ms\":").append(s.p99Millis())
                .append(",\"maxMs\":").append(s.maxMillis())
                .append(",\"retries\":").append(s.retries())
                .append(",\"cacheHits\":").append(s.cacheHits())
                .append(",\"recovered\":").append(s.recovered())
                .append(",\"outcomes\":{");
        int i = 0;
        for (Map.Entry<RequestSummary.Outcome, Long> outcome : s.outcomes().entrySet()) {
            if (i++ > 0) {
                sb.append(',');
            }
            string(sb, outcome.getKey().name()).append(':').append(outcome.getValue());
        }
        sb.append("}}");
    }

    private static StringBuilder field(StringBuilder sb, String name, String value) {
        return string(string(sb, name).append(':'), value);
    }

    static StringBuilder string(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '<' -> sb.append("\\u003c");
                case '>' -> sb.append("\\u003e");
                case '&' -> sb.append("\\u0026");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"');
    }
}
