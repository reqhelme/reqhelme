package io.github.reqhelme.client;

import java.util.Locale;
import java.util.Set;

/**
 * Redirect handling. Redirects are followed by ReqHelme itself (not the transport), so every hop
 * is bounded by the request deadline and passes through the same security checks.
 *
 * <ul>
 *   <li>303, and 301/302 for non-GET/HEAD requests: the next request is a GET without a body
 *       (only when {@code followUnsafeMethods} is set for 301/302).</li>
 *   <li>307/308 keep method and body; the body must be repeatable and the method safe, or
 *       {@code followUnsafeMethods} must be set.</li>
 *   <li>Cross-origin hops drop {@code Authorization}, {@code Cookie}, {@code Proxy-Authorization}
 *       and the configured sensitive headers.</li>
 *   <li>Loops and more than {@code maxRedirects} hops end with the last redirect response.</li>
 * </ul>
 * When a redirect is not followed, the 3xx response is returned to the caller unchanged.
 *
 * @param follow              follow redirects at all
 * @param maxRedirects        maximum hops
 * @param allowCrossOrigin    follow to another scheme/host/port
 * @param allowHttpsToHttp    follow a downgrade from https to http
 * @param followUnsafeMethods follow for non-safe methods (POST, PUT, PATCH, DELETE...)
 * @param sensitiveHeaders    extra headers removed on cross-origin hops (lower case)
 */
public record RedirectPolicy(boolean follow, int maxRedirects, boolean allowCrossOrigin, boolean allowHttpsToHttp,
                             boolean followUnsafeMethods, Set<String> sensitiveHeaders) {

    /** Do not follow redirects (default). */
    public static final RedirectPolicy NONE = new RedirectPolicy(false, 0, false, false, false, Set.of());

    public RedirectPolicy {
        if (maxRedirects < 0) {
            throw new IllegalArgumentException("maxRedirects must be >= 0");
        }
        sensitiveHeaders = sensitiveHeaders.stream().map(h -> h.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Follow up to 5 redirects for safe methods, across origins, never from https to http. */
    public static RedirectPolicy standard() {
        return new RedirectPolicy(true, 5, true, false, false, Set.of());
    }

    /** Follow only within the same origin. */
    public static RedirectPolicy sameOrigin() {
        return new RedirectPolicy(true, 5, false, false, false, Set.of());
    }

    public RedirectPolicy maxRedirects(int max) {
        return new RedirectPolicy(follow, max, allowCrossOrigin, allowHttpsToHttp, followUnsafeMethods,
                sensitiveHeaders);
    }

    public RedirectPolicy allowHttpsToHttp(boolean allow) {
        return new RedirectPolicy(follow, maxRedirects, allowCrossOrigin, allow, followUnsafeMethods,
                sensitiveHeaders);
    }

    public RedirectPolicy followUnsafeMethods(boolean allow) {
        return new RedirectPolicy(follow, maxRedirects, allowCrossOrigin, allowHttpsToHttp, allow, sensitiveHeaders);
    }

    public RedirectPolicy sensitiveHeaders(String... names) {
        return new RedirectPolicy(follow, maxRedirects, allowCrossOrigin, allowHttpsToHttp, followUnsafeMethods,
                Set.of(names));
    }
}
