package io.github.reqhelme.dashboard;

import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.result.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;

/** Dashboard on Spring WebFlux. Reactor is only needed here, by the application's own WebFlux stack. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnClass(RouterFunction.class)
class ReactiveDashboardConfiguration {

    @Bean
    RouterFunction<ServerResponse> reqHelmeDashboardRoutes(DashboardProperties properties, DiagnosticsRecorder recorder,
                                                           ReqHelmeProperties reqHelmeProperties) {
        return DashboardReactiveRoutes.create(properties.normalizedPath(), recorder, reqHelmeProperties);
    }

    @Bean
    SmartInitializingSingleton reqHelmeDashboardStartupCheck(DashboardProperties properties,
                                                             ObjectProvider<RequestMappingHandlerMapping> mappings) {
        return () -> {
            String path = properties.normalizedPath();
            mappings.orderedStream().forEach(mapping -> mapping.getHandlerMethods().forEach((info, handler) -> {
                for (PathPattern pattern : info.getPatternsCondition().getPatterns()) {
                    DashboardStartup.checkConflict(path, pattern.getPatternString(), handler);
                }
            }));
            DashboardStartup.warnAboutAccess(path);
        };
    }
}
