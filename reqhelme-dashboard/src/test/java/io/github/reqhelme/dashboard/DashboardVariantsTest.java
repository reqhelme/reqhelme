package io.github.reqhelme.dashboard;

import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.spring.boot.ReqHelmeAutoConfiguration;
import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.CacheControl;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

import java.text.MessageFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DashboardVariantsTest {

    private static final String ENABLED = "reqhelme.dashboard.enabled=true";
    private static final String CONTEXT_PATH = "/app";

    private static DiagnosticsRecorder recorderWithOneRequest() {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(10, Duration.ofHours(1), Clock.systemUTC());
        recorder.onComplete(new RequestSummary("r1", "orders", null, HttpMethod.GET, "http://api.test/orders/1",
                "/orders/{id}", 200, RequestSummary.Outcome.SUCCESS, RemoteOutcome.SUCCESS, null, Instant.now(),
                Duration.ofMillis(5), Map.of(ExecutionPhase.AWAIT_RESPONSE, Duration.ofMillis(5)), 1,
                RequestSummary.Source.NETWORK, null, null));
        return recorder;
    }

    @Test
    void startupLogsTheNetworkAccessWarning() {
        Logger logger = Logger.getLogger(DashboardStartup.LOGGER_NAME);
        List<String> messages = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                messages.add(MessageFormat.format(record.getMessage(), record.getParameters()));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        try {
            new WebApplicationContextRunner(AnnotationConfigWebApplicationContext::new)
                    .withConfiguration(AutoConfigurations.of(ReqHelmeAutoConfiguration.class,
                            ReqHelmeDashboardAutoConfiguration.class))
                    .withPropertyValues(ENABLED, "reqhelme.dashboard.path=/ops/http")
                    .run(context -> assertThat(context).hasNotFailed());
        } finally {
            logger.removeHandler(handler);
        }
        assertThat(messages).anySatisfy(message -> assertThat(message)
                .contains("'/ops/http'").contains("without authentication").contains("network level"));
    }

    @Test
    void worksBehindAServletContextPath() throws Exception {
        MockMvc mvc = MockMvcBuilders.routerFunctions(
                DashboardRoutes.create("/reqhelme", recorderWithOneRequest(), new ReqHelmeProperties())).build();
        mvc.perform(get(CONTEXT_PATH + "/reqhelme/api/overview").contextPath(CONTEXT_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.count").value(1));
        mvc.perform(get(CONTEXT_PATH + "/reqhelme").contextPath(CONTEXT_PATH)).andExpect(status().isOk());
    }

    @Test
    void webFluxRoutesServeTheSameApi() {
        WebTestClient client = WebTestClient.bindToRouterFunction(
                DashboardReactiveRoutes.create("/reqhelme", recorderWithOneRequest(), new ReqHelmeProperties())).build();
        client.get().uri("/reqhelme/api/overview").exchange()
                .expectStatus().isOk()
                .expectHeader().cacheControl(CacheControl.noStore())
                .expectBody().jsonPath("$.total.count").isEqualTo(1);
        client.get().uri("/reqhelme/api/requests?outcome=success").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.items[0].requestId").isEqualTo("r1");
        client.get().uri("/reqhelme/api/requests/missing").exchange().expectStatus().isNotFound();
        client.get().uri("/reqhelme").exchange()
                .expectStatus().isOk()
                .expectHeader().exists(DashboardRoutes.SECURITY_HEADER_CSP);
    }

    @Test
    void reactiveApplicationsGetTheDashboardToo() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReqHelmeAutoConfiguration.class,
                        ReqHelmeDashboardAutoConfiguration.class))
                .withPropertyValues(ENABLED)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(DiagnosticsRecorder.class)
                        .hasBean("reqHelmeDashboardRoutes"));
    }
}
