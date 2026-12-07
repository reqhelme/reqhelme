package io.github.reqhelme.dashboard;

import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.spring.boot.ReqHelmeAutoConfiguration;
import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.hamcrest.Matchers;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockServletContext;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RouterFunction;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DashboardTest {

    private static RequestSummary summary(String id, String client, RequestSummary.Outcome outcome, long millis) {
        return new RequestSummary(id, client, null, HttpMethod.GET, "http://api.test/orders/7", "/orders/{id}",
                outcome == RequestSummary.Outcome.SUCCESS ? 200 : -1, outcome, RemoteOutcome.SUCCESS,
                outcome == RequestSummary.Outcome.SUCCESS ? null
                        : new RequestSummary.Failure("Timeout", "<script>alert(1)</script>"),
                Instant.now(), Duration.ofMillis(millis), Map.of(ExecutionPhase.AWAIT_RESPONSE, Duration.ofMillis(millis)),
                1, RequestSummary.Source.NETWORK, null, null);
    }

    private MockMvc mvc(DiagnosticsRecorder recorder, String path) {
        RouterFunction<?> routes = DashboardRoutes.create(path, recorder, new ReqHelmeProperties());
        return MockMvcBuilders.routerFunctions(routes).build();
    }

    @Test
    void servesPageAndReadOnlyApis() throws Exception {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(100, Duration.ofHours(1), Clock.systemUTC());
        recorder.onComplete(summary("r1", "orders", RequestSummary.Outcome.SUCCESS, 12));
        recorder.onComplete(summary("r2", "orders", RequestSummary.Outcome.TIMEOUT, 900));
        MockMvc mvc = mvc(recorder, "/reqhelme");

        mvc.perform(get("/reqhelme")).andExpect(status().isOk())
                .andExpect(header().exists("Content-Security-Policy"))
                .andExpect(content().string(Matchers.containsString("ReqHelme diagnostics")));
        mvc.perform(get("/reqhelme/api/overview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total.count").value(2))
                .andExpect(jsonPath("$.series[0].endpoint").value("GET /orders/{id}"));
        mvc.perform(get("/reqhelme/api/requests?outcome=timeout")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].requestId").value("r2"));
        mvc.perform(get("/reqhelme/api/requests/r1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SUCCESS"));
        mvc.perform(get("/reqhelme/api/requests/missing")).andExpect(status().isNotFound());
    }

    @Test
    void customPathAndEscapedOutput() throws Exception {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(100, Duration.ofHours(1), Clock.systemUTC());
        recorder.onComplete(summary("r1", "orders", RequestSummary.Outcome.TIMEOUT, 5));
        MockMvc mvc = mvc(recorder, "/ops/http");
        mvc.perform(get("/ops/http/api/requests")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.not(Matchers.containsString("<script>"))));
        mvc.perform(get("/reqhelme")).andExpect(status().isNotFound());
    }

    @Test
    void retentionIsBoundedAndDropsAreCounted() {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(3, Duration.ofHours(1), Clock.systemUTC());
        for (int i = 0; i < 10; i++) {
            recorder.onComplete(summary("r" + i, "c", RequestSummary.Outcome.SUCCESS, i));
        }
        DiagnosticsRecorder.Overview overview = recorder.overview();
        assertThat(overview.retained()).isEqualTo(3);
        assertThat(overview.dropped()).isEqualTo(7);
        assertThat(overview.total().count()).isEqualTo(10);
        assertThat(recorder.requests(0, 10, s -> true)).extracting(RequestSummary::requestId)
                .containsExactly("r9", "r8", "r7");
    }

    @Test
    void seriesCardinalityIsBounded() {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(10, null, Clock.systemUTC());
        for (int i = 0; i < DiagnosticsRecorder.MAX_SERIES + 50; i++) {
            recorder.onComplete(summary("r" + i, "client-" + i, RequestSummary.Outcome.SUCCESS, 1));
        }
        assertThat(recorder.overview().series()).hasSize(DiagnosticsRecorder.MAX_SERIES + 1);
    }

    @Test
    void samplingKeepsFailuresAndCountsEverything() {
        DiagnosticsRecorder recorder = new DiagnosticsRecorder(100, null, Clock.systemUTC(), 0.0);
        for (int i = 0; i < 10; i++) {
            recorder.onComplete(summary("ok" + i, "c", RequestSummary.Outcome.SUCCESS, 1));
        }
        recorder.onComplete(summary("bad", "c", RequestSummary.Outcome.TIMEOUT, 1));
        DiagnosticsRecorder.Overview overview = recorder.overview();
        assertThat(overview.total().count()).isEqualTo(11);
        assertThat(overview.retained()).isEqualTo(1);
        assertThat(overview.sampledOut()).isEqualTo(10);
        assertThat(recorder.request("bad")).isPresent();
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner(
            DashboardTest::servletContext)
            .withConfiguration(AutoConfigurations.of(ReqHelmeAutoConfiguration.class,
                    ReqHelmeDashboardAutoConfiguration.class));

    @Test
    void disabledByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(DiagnosticsRecorder.class));
    }

    @Test
    void enabledWithOneProperty() {
        runner.withPropertyValues("reqhelme.dashboard.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(DiagnosticsRecorder.class)
                        .hasBean("reqHelmeDashboardRoutes"));
    }

    @Test
    void neverRegistersSecurityInfrastructure() {
        runner.withPropertyValues("reqhelme.dashboard.enabled=true")
                .run(context -> {
                    assertThat(context.getBeansOfType(Filter.class)).isEmpty();
                    assertThat(context.getBeanDefinitionNames())
                            .noneMatch(name -> name.toLowerCase(Locale.ROOT).contains("security"));
                });
    }

    /** A web context with a mock servlet context, which {@code @EnableWebMvc} needs. */
    static GenericWebApplicationContext servletContext() {
        GenericWebApplicationContext context = new GenericWebApplicationContext();
        context.setServletContext(new MockServletContext());
        return context;
    }

    @Test
    void conflictingApplicationMappingFailsStartup() {
        runner.withPropertyValues("reqhelme.dashboard.enabled=true")
                .withUserConfiguration(ConflictingApplication.class)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("conflicts with"));
    }

    @Test
    void customPathAvoidsConflict() {
        runner.withPropertyValues("reqhelme.dashboard.enabled=true", "reqhelme.dashboard.path=/ops/http")
                .withUserConfiguration(ConflictingApplication.class)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(DiagnosticsRecorder.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class ConflictingApplication {

        @Bean
        StatusController statusController() {
            return new StatusController();
        }
    }

    @RestController
    static class StatusController {

        @GetMapping("/reqhelme/status")
        String status() {
            return "ok";
        }
    }
}
