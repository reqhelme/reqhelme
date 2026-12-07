package io.github.reqhelme.dashboard;

import io.github.reqhelme.spring.boot.ReqHelmeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.Clock;

/**
 * Serves the dashboard when {@code reqhelme.dashboard.enabled=true}, on Spring MVC or WebFlux.
 * Adds no filters, no authentication and no security configuration; restricting who can reach the
 * path is done at the network level, and a warning says so at startup.
 */
@AutoConfiguration(after = ReqHelmeAutoConfiguration.class)
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = DashboardProperties.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(DashboardProperties.class)
@Import({ServletDashboardConfiguration.class, ReactiveDashboardConfiguration.class})
public class ReqHelmeDashboardAutoConfiguration {

    @Bean
    public DiagnosticsRecorder reqHelmeDiagnosticsRecorder(DashboardProperties properties) {
        return new DiagnosticsRecorder(properties.getMaxRetainedRequests(), properties.getMaxAge(), Clock.systemUTC(),
                properties.getSuccessSampleRate());
    }

    /** Records every Spring-managed client's requests. */
    @Bean
    public ReqHelmeAutoConfiguration.InfrastructureDefaults reqHelmeDashboardRecording(DiagnosticsRecorder recorder) {
        return builder -> builder.observer(recorder);
    }
}
