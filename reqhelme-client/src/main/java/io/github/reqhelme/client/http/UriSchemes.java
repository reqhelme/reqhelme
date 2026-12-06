package io.github.reqhelme.client.http;

import java.net.URI;
import java.util.Locale;

/** The URI schemes ReqHelme sends requests to, and their default ports. */
public final class UriSchemes {

    public static final String HTTP = "http";
    public static final String HTTPS = "https";

    public static final int HTTP_DEFAULT_PORT = 80;
    public static final int HTTPS_DEFAULT_PORT = 443;

    private UriSchemes() {
    }

    public static boolean isHttp(String scheme) {
        return HTTP.equalsIgnoreCase(scheme) || HTTPS.equalsIgnoreCase(scheme);
    }

    public static boolean isHttps(String scheme) {
        return HTTPS.equalsIgnoreCase(scheme);
    }

    /** Explicit port, or the scheme's default; {@code -1} for unknown schemes without a port. */
    public static int effectivePort(String scheme, int port) {
        if (port != -1) {
            return port;
        }
        String lower = scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case HTTPS -> HTTPS_DEFAULT_PORT;
            case HTTP -> HTTP_DEFAULT_PORT;
            default -> -1;
        };
    }

    public static int effectivePort(URI uri) {
        return effectivePort(uri.getScheme(), uri.getPort());
    }
}
