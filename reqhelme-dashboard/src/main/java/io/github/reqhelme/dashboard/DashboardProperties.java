package io.github.reqhelme.dashboard;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * {@code reqhelme.dashboard.*}. Only {@code enabled} is needed; the rest have sensible defaults.
 */
@ConfigurationProperties(DashboardProperties.PREFIX)
public class DashboardProperties {

    public static final String PREFIX = "reqhelme.dashboard";
    public static final String DEFAULT_PATH = "/reqhelme";

    /** Serve the dashboard. Off by default. Restrict access to the path at the network level. */
    private boolean enabled;

    /** Base path, relative to the servlet context path. */
    private String path = DEFAULT_PATH;

    /** Most recent requests kept for the request list (older ones are dropped and counted). */
    private int maxRetainedRequests = 1000;

    /** Requests older than this are dropped from the list. */
    private Duration maxAge = Duration.ofHours(24);

    /**
     * Share of successful requests kept in the request list, 0.0 to 1.0 (default 1.0). Failures are
     * always kept and the endpoint statistics always count every request.
     */
    private double successSampleRate = 1.0;

    public double getSuccessSampleRate() {
        return successSampleRate;
    }

    public void setSuccessSampleRate(double successSampleRate) {
        if (!(successSampleRate >= 0.0 && successSampleRate <= 1.0)) {
            throw new IllegalArgumentException("success-sample-rate must be between 0.0 and 1.0");
        }
        this.successSampleRate = successSampleRate;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public int getMaxRetainedRequests() {
        return maxRetainedRequests;
    }

    public void setMaxRetainedRequests(int maxRetainedRequests) {
        this.maxRetainedRequests = maxRetainedRequests;
    }

    public Duration getMaxAge() {
        return maxAge;
    }

    public void setMaxAge(Duration maxAge) {
        this.maxAge = maxAge;
    }

    /** Normalized base path: leading slash, no trailing slash. */
    String normalizedPath() {
        String p = path == null || path.isBlank() ? DEFAULT_PATH : path.trim();
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }
}
