package io.github.reqhelme.dashboard;

import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

/** Read-only routes under the dashboard base path. Everything is GET; nothing changes state. */
final class DashboardRoutes {

    static final String API_OVERVIEW = "/api/overview";
    static final String API_REQUESTS = "/api/requests";
    static final String API_REQUEST = "/api/requests/{id}";
    static final String API_CONFIG = "/api/config";

    private static final String PAGE_RESOURCE = "/io/github/reqhelme/dashboard/index.html";
    static final String PARAM_PAGE = "page";
    static final String PARAM_SIZE = "size";
    static final String PARAM_OUTCOME = "outcome";
    static final String PARAM_CLIENT = "client";
    static final String PATH_ID = "id";
    static final int DEFAULT_PAGE_SIZE = 50;
    static final int MAX_PAGE_SIZE = 200;
    static final String SECURITY_HEADER_CSP = "Content-Security-Policy";
    static final String CSP = "default-src 'self'; script-src 'unsafe-inline' 'self'; "
            + "style-src 'unsafe-inline' 'self'; connect-src 'self'; frame-ancestors 'none'";
    static final String NO_SNIFF_HEADER = "X-Content-Type-Options";
    static final String NO_SNIFF = "nosniff";

    private DashboardRoutes() {
    }

    static RouterFunction<ServerResponse> create(String basePath, DiagnosticsRecorder recorder,
                                                 ReqHelmeProperties properties) {
        String page = loadPage();
        return RouterFunctions.route()
                .GET(basePath, request -> html(page))
                .GET(basePath + "/", request -> html(page))
                .GET(basePath + API_OVERVIEW, request -> json(DashboardJson.overview(recorder.overview())))
                .GET(basePath + API_REQUESTS, request -> requests(request, recorder))
                .GET(basePath + API_REQUEST, request -> recorder.request(request.pathVariable(PATH_ID))
                        .map(summary -> json(DashboardJson.request(summary)))
                        .orElseGet(() -> ServerResponse.notFound().build()))
                .GET(basePath + API_CONFIG, request -> json(DashboardJson.config(properties)))
                .build();
    }

    private static ServerResponse requests(ServerRequest request, DiagnosticsRecorder recorder) {
        return json(requestsJson(recorder, name -> request.param(name).orElse(null)));
    }

    /** The paginated, filtered request list; shared with the WebFlux routes. */
    static String requestsJson(DiagnosticsRecorder recorder, Function<String, String> params) {
        int page = Math.max(0, intParam(params.apply(PARAM_PAGE), 0));
        int size = Math.clamp(intParam(params.apply(PARAM_SIZE), DEFAULT_PAGE_SIZE), 1, MAX_PAGE_SIZE);
        Predicate<RequestSummary> filter = summary -> true;
        String outcome = params.apply(PARAM_OUTCOME);
        if (outcome != null) {
            String wanted = outcome.toUpperCase(Locale.ROOT);
            filter = filter.and(summary -> summary.outcome().name().equals(wanted));
        }
        String client = params.apply(PARAM_CLIENT);
        if (client != null) {
            filter = filter.and(summary -> client.equals(summary.clientName()));
        }
        return DashboardJson.requests(recorder.requests(page, size, filter), page, size);
    }

    private static int intParam(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static ServerResponse json(String body) {
        return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .header(NO_SNIFF_HEADER, NO_SNIFF).body(body);
    }

    private static ServerResponse html(String page) {
        return ServerResponse.ok().contentType(MediaType.TEXT_HTML).cacheControl(CacheControl.noStore())
                .header(SECURITY_HEADER_CSP, CSP).header(NO_SNIFF_HEADER, NO_SNIFF).body(page);
    }

    static String loadPage() {
        try (InputStream in = DashboardRoutes.class.getResourceAsStream(PAGE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Dashboard page resource is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
