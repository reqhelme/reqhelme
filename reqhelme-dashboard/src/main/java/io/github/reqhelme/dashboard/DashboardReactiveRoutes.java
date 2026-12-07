package io.github.reqhelme.dashboard;

import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/** WebFlux counterpart of {@link DashboardRoutes}: same paths, JSON and headers. */
final class DashboardReactiveRoutes {

    private DashboardReactiveRoutes() {
    }

    static RouterFunction<ServerResponse> create(String basePath, DiagnosticsRecorder recorder,
                                                 ReqHelmeProperties properties) {
        String page = DashboardRoutes.loadPage();
        return RouterFunctions.route()
                .GET(basePath, request -> html(page))
                .GET(basePath + "/", request -> html(page))
                .GET(basePath + DashboardRoutes.API_OVERVIEW,
                        request -> json(DashboardJson.overview(recorder.overview())))
                .GET(basePath + DashboardRoutes.API_REQUESTS, request -> json(DashboardRoutes.requestsJson(recorder,
                        name -> request.queryParam(name).orElse(null))))
                .GET(basePath + DashboardRoutes.API_REQUEST, request -> recorder
                        .request(request.pathVariable(DashboardRoutes.PATH_ID))
                        .map(summary -> json(DashboardJson.request(summary)))
                        .orElseGet(() -> ServerResponse.notFound().build()))
                .GET(basePath + DashboardRoutes.API_CONFIG, request -> json(DashboardJson.config(properties)))
                .build();
    }

    private static Mono<ServerResponse> json(String body) {
        return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .header(DashboardRoutes.NO_SNIFF_HEADER, DashboardRoutes.NO_SNIFF).bodyValue(body);
    }

    private static Mono<ServerResponse> html(String page) {
        return ServerResponse.ok().contentType(MediaType.TEXT_HTML).cacheControl(CacheControl.noStore())
                .header(DashboardRoutes.SECURITY_HEADER_CSP, DashboardRoutes.CSP)
                .header(DashboardRoutes.NO_SNIFF_HEADER, DashboardRoutes.NO_SNIFF).bodyValue(page);
    }
}
