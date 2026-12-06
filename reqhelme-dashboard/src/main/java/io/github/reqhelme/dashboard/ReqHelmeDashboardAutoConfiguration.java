package io.github.reqhelme.dashboard;

import io.github.reqhelme.spring.boot.ReqHelmeAutoConfiguration;
import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Clock;

/**
 * Serves the dashboard when {@code reqhelme.dashboard.enabled=true} in a servlet web application.
 * Adds no filters, no authentication and no security configuration; restricting who can reach the
 * path is done at the network level, and a warning says so at startup.
 */
@AutoConfiguration(after = ReqHelmeAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(RouterFunction.class)
@ConditionalOnProperty(prefix = DashboardProperties.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(DashboardProperties.class)
public class ReqHelmeDashboardAutoConfiguration {

    private static final System.Logger LOG = System.getLogger(ReqHelmeDashboardAutoConfiguration.class.getName());

    @Bean
    public DiagnosticsRecorder reqHelmeDiagnosticsRecorder(DashboardProperties properties) {
        return new DiagnosticsRecorder(properties.getMaxRetainedRequests(), properties.getMaxAge(), Clock.systemUTC());
    }

    /** Records every Spring-managed client's requests. */
    @Bean
    public ReqHelmeAutoConfiguration.InfrastructureDefaults reqHelmeDashboardRecording(DiagnosticsRecorder recorder) {
        return builder -> builder.observer(recorder);
    }

    @Bean
    public RouterFunction<ServerResponse> reqHelmeDashboardRoutes(DashboardProperties properties,
                                                                  DiagnosticsRecorder recorder,
                                                                  ReqHelmeProperties reqHelmeProperties) {
        return DashboardRoutes.create(properties.normalizedPath(), recorder, reqHelmeProperties);
    }

    /** Fails on path collisions with application endpoints and logs the access warning. */
    @Bean
    public SmartInitializingSingleton reqHelmeDashboardStartupCheck(DashboardProperties properties,
                                                                    ObjectProvider<RequestMappingHandlerMapping> mappings) {
        return () -> {
            String path = properties.normalizedPath();
            mappings.orderedStream().forEach(mapping -> mapping.getHandlerMethods().forEach((info, handler) -> {
                for (String pattern : patterns(info)) {
                    if (pattern.equals(path) || pattern.startsWith(path + "/")) {
                        throw new IllegalStateException("reqhelme.dashboard.path '" + path + "' conflicts with "
                                + handler + " mapped to '" + pattern + "'; choose another path");
                    }
                }
            }));
            LOG.log(System.Logger.Level.WARNING, "ReqHelme dashboard is enabled at ''{0}'' without authentication. "
                    + "Anyone who can reach this path can read request diagnostics; restrict it at the network level "
                    + "(firewall, ingress or proxy rules).", path);
        };
    }

    private static Iterable<String> patterns(RequestMappingInfo info) {
        return info.getPatternValues();
    }
}
