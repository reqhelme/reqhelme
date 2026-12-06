package io.github.reqhelme.client.http;

import java.net.IDN;
import java.net.URI;
import java.util.Locale;

/**
 * Host or origin matcher. Matching is exact on normalized names (lower case, IDN to ASCII,
 * trailing dot removed) and never by substring: {@code api.pay.com} does not match
 * {@code api.pay.com.evil.net}. {@code *.pay.com} matches subdomains only, on a label boundary.
 */
public final class HostPattern {

    private final String raw;
    private final String scheme;
    private final String host;
    private final int port;
    private final boolean wildcard;

    private HostPattern(String raw, String scheme, String host, int port, boolean wildcard) {
        this.raw = raw;
        this.scheme = scheme;
        this.host = host;
        this.port = port;
        this.wildcard = wildcard;
    }

    public static HostPattern parse(String pattern) {
        String value = pattern.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Host pattern must not be empty");
        }
        if (value.contains("://")) {
            URI origin = URI.create(value);
            if (origin.getHost() == null || (origin.getRawPath() != null && !origin.getRawPath().isEmpty()
                    && !"/".equals(origin.getRawPath()))) {
                throw new IllegalArgumentException("Origin must be scheme://host[:port]: " + pattern);
            }
            String scheme = origin.getScheme().toLowerCase(Locale.ROOT);
            return new HostPattern(value, scheme, normalize(origin.getHost()), effectivePort(scheme, origin.getPort()),
                    false);
        }
        if (value.startsWith("*.")) {
            return new HostPattern(value, null, normalize(value.substring(2)), -1, true);
        }
        if (value.indexOf('*') >= 0 || value.indexOf('/') >= 0 || value.indexOf(':') >= 0) {
            throw new IllegalArgumentException("Unsupported host pattern: " + pattern);
        }
        return new HostPattern(value, null, normalize(value), -1, false);
    }

    public boolean matches(URI uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String target = normalize(uri.getHost());
        if (wildcard) {
            return target.endsWith("." + host);
        }
        if (!target.equals(host)) {
            return false;
        }
        if (scheme == null) {
            return true;
        }
        String targetScheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        return scheme.equals(targetScheme) && port == effectivePort(targetScheme, uri.getPort());
    }

    public boolean isExact() {
        return !wildcard;
    }

    public String key() {
        return scheme == null ? (wildcard ? "*." + host : host) : scheme + "://" + host + ":" + port;
    }

    public static String normalize(String host) {
        String h = host;
        if (h.startsWith("[") && h.endsWith("]")) {
            return h.toLowerCase(Locale.ROOT);
        }
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return IDN.toASCII(h, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
    }

    private static int effectivePort(String scheme, int port) {
        if (port != -1) {
            return port;
        }
        return "https".equals(scheme) ? 443 : "http".equals(scheme) ? 80 : -1;
    }

    @Override
    public String toString() {
        return raw;
    }
}
