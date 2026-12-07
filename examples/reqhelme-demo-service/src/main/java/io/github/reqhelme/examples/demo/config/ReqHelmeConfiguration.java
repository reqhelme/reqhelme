package io.github.reqhelme.examples.demo.config;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.orchestration.OrderedExecutor;
import io.github.reqhelme.spring.boot.ReqHelmeClientCustomizer;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Java side of the configuration: what YAML cannot express. Everything else lives in demo.yml.
 */
@Configuration(proxyBeanMethods = false)
public class ReqHelmeConfiguration {

    /** Every managed client carries the caller's MDC into async work and retries. */
    @Bean
    ReqHelmeClientCustomizer mdcPropagation() {
        return builder -> builder.contextPropagator(
                ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear));
    }

    /** Per-account ordering for ledger writes. */
    @Bean(destroyMethod = "close")
    OrderedExecutor ledgerExecutor() {
        return OrderedExecutor.builder().name("ledger").build();
    }
}
