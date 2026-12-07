package io.github.reqhelme.dashboard;

import io.github.reqhelme.spring.boot.ReqHelmeProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Dashboard on Spring MVC. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(RouterFunction.class)
class ServletDashboardConfiguration {

    @Bean
    RouterFunction<ServerResponse> reqHelmeDashboardRoutes(DashboardProperties properties, DiagnosticsRecorder recorder,
                                                           ReqHelmeProperties reqHelmeProperties) {
        return DashboardRoutes.create(properties.normalizedPath(), recorder, reqHelmeProperties);
    }

    /** Fails on path collisions with application endpoints and logs the access warning. */
    @Bean
    SmartInitializingSingleton reqHelmeDashboardStartupCheck(DashboardProperties properties,
                                                             ObjectProvider<RequestMappingHandlerMapping> mappings) {
        return () -> {
            String path = properties.normalizedPath();
            mappings.orderedStream().forEach(mapping -> mapping.getHandlerMethods().forEach((info, handler) -> {
                for (String pattern : info.getPatternValues()) {
                    DashboardStartup.checkConflict(path, pattern, handler);
                }
            }));
            DashboardStartup.warnAboutAccess(path);
        };
    }
}
