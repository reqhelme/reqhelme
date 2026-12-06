package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.RedirectPolicy;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.RequestBody;
import io.github.reqhelme.core.ExecutionContext;

import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Follows redirects according to a {@link RedirectPolicy}; see that class for the rules. */
final class RedirectFollower {

    @FunctionalInterface
    interface Sender {
        ClientResponse send(ClientRequest request) throws IOException;
    }

    private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "cookie", "proxy-authorization");
    private static final int DRAIN_LIMIT = 64 * 1024;

    private RedirectFollower() {
    }

    static ClientResponse follow(ClientRequest request, ClientResponse response, RedirectPolicy policy,
                                 ExecutionContext context, Sender sender) throws IOException {
        ClientRequest current = request;
        ClientResponse last = response;
        Set<URI> visited = new HashSet<>();
        visited.add(current.uri().normalize());
        for (int hop = 0; hop < policy.maxRedirects(); hop++) {
            ClientRequest next = nextRequest(current, last, policy, visited);
            if (next == null) {
                return last;
            }
            context.checkActive();
            discard(last);
            current = next;
            last = sender.send(current);
            context.responseStatus(last.status().value());
        }
        return last;
    }

    private static ClientRequest nextRequest(ClientRequest current, ClientResponse response, RedirectPolicy policy,
                                             Set<URI> visited) {
        int status = response.status().value();
        if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
            return null;
        }
        String location = response.headers().getFirst(HttpHeaders.LOCATION);
        if (location == null || location.isBlank()) {
            return null;
        }
        URI target;
        try {
            target = current.uri().resolve(location.trim()).normalize();
        } catch (IllegalArgumentException e) {
            return null;
        }
        String scheme = target.getScheme() == null ? "" : target.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || target.getHost() == null) {
            return null;
        }
        if ("https".equalsIgnoreCase(current.uri().getScheme()) && scheme.equals("http") && !policy.allowHttpsToHttp()) {
            return null;
        }
        boolean crossOrigin = !sameOrigin(current.uri(), target);
        if (crossOrigin && !policy.allowCrossOrigin()) {
            return null;
        }

        HttpMethod method = current.method();
        RequestBody body = current.body();
        boolean switchToGet = status == 303
                || ((status == 301 || status == 302) && !HttpMethod.GET.equals(method) && !HttpMethod.HEAD.equals(method));
        if (switchToGet) {
            if (status != 303 && !policy.followUnsafeMethods()) {
                return null;
            }
            method = HttpMethod.HEAD.equals(method) ? HttpMethod.HEAD : HttpMethod.GET;
            body = RequestBody.empty();
        } else if ((!method.isSafe() && !policy.followUnsafeMethods()) || !body.repeatable()) {
            return null;
        }
        if (!visited.add(target)) {
            return null;
        }

        ClientRequest.Builder builder = current.mutate().uri(target).method(method).body(body);
        if (switchToGet) {
            builder.headers().remove(HttpHeaders.CONTENT_TYPE).remove(HttpHeaders.CONTENT_LENGTH);
        }
        if (crossOrigin) {
            for (String name : Set.copyOf(builder.headers().names())) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (CREDENTIAL_HEADERS.contains(lower) || policy.sensitiveHeaders().contains(lower)) {
                    builder.headers().remove(name);
                }
            }
        }
        return builder.build();
    }

    static boolean sameOrigin(URI a, URI b) {
        return Objects.equals(lower(a.getScheme()), lower(b.getScheme()))
                && Objects.equals(lower(a.getHost()), lower(b.getHost()))
                && port(a) == port(b);
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static void discard(ClientResponse response) {
        try {
            response.body().readNBytes(DRAIN_LIMIT);
        } catch (IOException | RuntimeException ignored) {
            // the response is closed below either way
        } finally {
            response.close();
        }
    }
}
