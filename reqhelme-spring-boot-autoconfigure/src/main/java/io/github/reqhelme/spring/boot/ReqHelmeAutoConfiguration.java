package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.error.ReqHelmeAdvice;
import io.micrometer.core.instrument.MeterRegistry;
import io.github.reqhelme.jackson.ReqHelmeJackson;
import io.github.reqhelme.micrometer.MicrometerObserver;
import io.github.reqhelme.micrometer.ObservationInterceptor;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.OrderUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Spring Boot 4 auto-configuration. Provides:
 * <ul>
 *   <li>{@code ReqHelmeClient.Builder}: immutable and therefore a safe singleton; already carries
 *       {@code reqhelme.defaults}, the application's Jackson {@code JsonMapper}, {@code @ReqHelmeAdvice}
 *       handlers and global customizers;</li>
 *   <li>{@link ReqHelmeClients} and one qualifier-only bean per {@code reqhelme.clients.<name>};</li>
 *   <li>a general-purpose {@code ReqHelmeClient} when the application defines none.</li>
 * </ul>
 * Every bean backs off when the application defines its own.
 */
@AutoConfiguration(afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@ConditionalOnClass(ReqHelmeClient.class)
@EnableConfigurationProperties(ReqHelmeProperties.class)
public class ReqHelmeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "reqHelmeExceptionHandlers")
    public ExceptionHandlers reqHelmeExceptionHandlers(ApplicationContext context) {
        List<Object> advices = new ArrayList<>(context.getBeansWithAnnotation(ReqHelmeAdvice.class).values());
        for (Object advice : advices) {
            if (AopUtils.isAopProxy(advice)) {
                throw new IllegalStateException("@ReqHelmeAdvice beans must not be proxied: "
                        + AopUtils.getTargetClass(advice).getName());
            }
        }
        // Lowest precedence first: an advice with a higher @Order precedence replaces handlers of
        // lower-precedence advice (e.g. a shared library's) for the same scope and exception type.
        // Advice beans with the same order are combined, and conflicts between them are rejected.
        advices.sort(Comparator.comparingInt(ReqHelmeAutoConfiguration::adviceOrder).reversed());
        ExceptionHandlers result = ExceptionHandlers.empty();
        int index = 0;
        while (index < advices.size()) {
            int order = adviceOrder(advices.get(index));
            ExceptionHandlers.Builder sameOrder = ExceptionHandlers.builder();
            while (index < advices.size() && adviceOrder(advices.get(index)) == order) {
                sameOrder.advice(advices.get(index++));
            }
            result = result.overriddenBy(sameOrder.build());
        }
        return result;
    }

    private static int adviceOrder(Object advice) {
        return advice instanceof Ordered ordered ? ordered.getOrder()
                : OrderUtils.getOrder(advice.getClass(), Ordered.LOWEST_PRECEDENCE);
    }

    @Bean
    @ConditionalOnMissingBean
    public ReqHelmeBuilderFactory reqHelmeBuilderFactory(ReqHelmeProperties properties, BeanFactory beanFactory,
                                                         ObjectProvider<SslBundles> sslBundles,
                                                         ObjectProvider<ReqHelmeClientCustomizer> customizers,
                                                         ObjectProvider<InfrastructureDefaults> infrastructure,
                                                         ExceptionHandlers reqHelmeExceptionHandlers) {
        List<UnaryOperator<ReqHelmeClient.Builder>> steps = infrastructure.orderedStream()
                .<UnaryOperator<ReqHelmeClient.Builder>>map(d -> d::apply)
                .toList();
        return new ReqHelmeBuilderFactory(properties, beanFactory, sslBundles, reqHelmeExceptionHandlers, steps,
                customizers.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public ReqHelmeClient.Builder reqHelmeClientBuilder(ReqHelmeBuilderFactory factory) {
        return factory.general();
    }

    @Bean
    @ConditionalOnMissingBean
    public ReqHelmeClients reqHelmeClients(ReqHelmeProperties properties, ReqHelmeBuilderFactory factory) {
        return new ReqHelmeClients(properties.getClients().keySet(), factory);
    }

    @Bean
    @ConditionalOnMissingBean(ReqHelmeClient.class)
    public ReqHelmeClient reqHelmeClient(ReqHelmeClient.Builder reqHelmeClientBuilder) {
        return reqHelmeClientBuilder.build();
    }

    @Bean
    public static NamedClientRegistrar reqHelmeNamedClientRegistrar() {
        return new NamedClientRegistrar();
    }

    /** Lowest-precedence builder steps contributed by application infrastructure. */
    @FunctionalInterface
    public interface InfrastructureDefaults {
        ReqHelmeClient.Builder apply(ReqHelmeClient.Builder builder);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {"io.github.reqhelme.micrometer.MicrometerObserver",
            "io.micrometer.core.instrument.MeterRegistry"})
    static class MicrometerConfiguration {

        /**
         * One instrumentation path: the application's ObservationRegistry when present (metrics and
         * tracing through its handlers), otherwise a plain timer in the unique MeterRegistry.
         */
        @Bean
        InfrastructureDefaults reqHelmeMetrics(ObjectProvider<ObservationRegistry> observations,
                                               ObjectProvider<MeterRegistry> meters) {
            return builder -> {
                ObservationRegistry observationRegistry = observations.getIfUnique();
                if (observationRegistry != null && !observationRegistry.isNoop()) {
                    return builder.requestInterceptor(ObservationInterceptor.create(observationRegistry));
                }
                MeterRegistry meterRegistry = meters.getIfUnique();
                return meterRegistry == null ? builder : builder.observer(MicrometerObserver.create(meterRegistry));
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(CacheManager.class)
    static class SpringCacheConfiguration {

        /** Stores responses in {@code reqhelme.cache.spring-cache} when that property is set. */
        @Bean
        InfrastructureDefaults reqHelmeSpringResponseCache(ReqHelmeProperties properties,
                                                           ObjectProvider<CacheManager> cacheManagers) {
            return builder -> {
                String name = properties.getCache().getSpringCache();
                if (name == null || name.isBlank()) {
                    return builder;
                }
                CacheManager manager = cacheManagers.getIfUnique();
                if (manager == null) {
                    throw new IllegalStateException("reqhelme.cache.spring-cache is set to '" + name
                            + "' but there is no unique CacheManager bean");
                }
                Cache cache = manager.getCache(name);
                if (cache == null) {
                    throw new IllegalStateException("CacheManager has no cache named '" + name + "'");
                }
                return builder.responseCache(new SpringCacheResponseCache(cache, properties.getCache().isShared()));
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({ReqHelmeJackson.class, JsonMapper.class})
    static class JacksonConfiguration {

        /** Uses the application's configured JsonMapper (modules, naming, mixins) instead of a new one. */
        @Bean
        InfrastructureDefaults reqHelmeApplicationJsonMapper(ObjectProvider<JsonMapper> jsonMapper) {
            return builder -> {
                JsonMapper mapper = jsonMapper.getIfUnique();
                return mapper == null ? builder : builder.apply(ReqHelmeJackson.jsonMapper(mapper));
            };
        }
    }
}
