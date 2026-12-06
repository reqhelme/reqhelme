package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.RedirectPolicy;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.util.ClassUtils;

import javax.net.ssl.SSLContext;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/** Applies {@link ReqHelmeProperties.Client} values to a builder; unset values are left untouched. */
final class ClientPropertiesApplier {

    private static final Set<String> CREDENTIAL_HEADERS =
            Set.of("authorization", "proxy-authorization", "cookie", "x-api-key");

    private final BeanFactory beanFactory;
    private final ObjectProvider<SslBundles> sslBundles;

    ClientPropertiesApplier(BeanFactory beanFactory, ObjectProvider<SslBundles> sslBundles) {
        this.beanFactory = beanFactory;
        this.sslBundles = sslBundles;
    }

    /**
     * @param parent            values the nested redirect settings inherit from, or {@code null}
     * @param path              property prefix used in error messages
     * @param allowCredentials  whether credential headers may be configured (never in global defaults)
     */
    ReqHelmeClient.Builder apply(ReqHelmeClient.Builder builder, ReqHelmeProperties.Client properties,
                                 ReqHelmeProperties.Client parent, String path, boolean allowCredentials) {
        ReqHelmeClient.Builder b = builder;
        if (properties.getBaseUrl() != null) {
            b = b.baseUrl(properties.getBaseUrl());
        }
        if (properties.getTimeout() != null) {
            b = b.timeout(properties.getTimeout());
        }
        if (properties.getConnectTimeout() != null) {
            b = b.connectTimeout(properties.getConnectTimeout());
        }
        if (properties.getReadInactivityTimeout() != null) {
            b = b.readInactivityTimeout(properties.getReadInactivityTimeout());
        }
        if (properties.getMaxConcurrentRequests() != null) {
            b = b.maxConcurrentRequests(properties.getMaxConcurrentRequests());
        }
        if (properties.getMaxQueuedRequests() != null) {
            b = b.maxQueuedRequests(properties.getMaxQueuedRequests());
        }
        if (properties.getHttp2() != null) {
            b = b.http2(properties.getHttp2());
        }
        if (properties.getMaxResponseBodySize() != null) {
            b = b.maxResponseBodySize(properties.getMaxResponseBodySize().toBytes());
        }
        if (properties.getHeaders() != null) {
            for (Map.Entry<String, String> header : properties.getHeaders().entrySet()) {
                if (!allowCredentials && CREDENTIAL_HEADERS.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                    throw new ReqHelmeConfigurationException(path + ".headers." + header.getKey()
                            + " is a credential header and cannot be a global default; configure it per client");
                }
                b = b.defaultHeader(header.getKey(), header.getValue());
            }
        }
        if (properties.getJsonMapper() != null) {
            b = jsonMapper(b, properties.getJsonMapper(), path + ".json-mapper");
        }
        if (properties.getExecutor() != null) {
            b = b.executor(bean(properties.getExecutor(), Executor.class, path + ".executor"));
        }
        b = ssl(b, properties.getSsl(), path + ".ssl");
        b = proxy(b, properties.getProxy(), path + ".proxy");
        b = redirects(b, properties.getRedirects(), parent == null ? null : parent.getRedirects());
        b = logging(b, properties.getLogging(), parent == null ? null : parent.getLogging());
        return b;
    }

    private ReqHelmeClient.Builder ssl(ReqHelmeClient.Builder builder, ReqHelmeProperties.Ssl ssl, String path) {
        if (ssl == null) {
            return builder;
        }
        ReqHelmeClient.Builder b = builder;
        if (ssl.getBundle() != null) {
            SslBundles bundles = sslBundles.getIfAvailable();
            if (bundles == null) {
                throw new ReqHelmeConfigurationException(path + ".bundle is set but no SslBundles bean is available");
            }
            SSLContext context;
            try {
                context = bundles.getBundle(ssl.getBundle()).createSslContext();
            } catch (RuntimeException e) {
                throw new ReqHelmeConfigurationException(path + ".bundle: SSL bundle '" + ssl.getBundle()
                        + "' cannot be used (" + e.getClass().getSimpleName() + ")", e);
            }
            b = b.sslContext(context);
        }
        Boolean verifyCertificates = ssl.getVerifyCertificates();
        Boolean verifyHostname = ssl.getVerifyHostname();
        List<String> protocols = ssl.getProtocols();
        if (verifyCertificates != null || verifyHostname != null || protocols != null) {
            b = b.ssl(tls -> {
                var t = tls;
                if (verifyCertificates != null) {
                    t = t.verifyCertificates(verifyCertificates);
                }
                if (verifyHostname != null) {
                    t = t.verifyHostname(verifyHostname);
                }
                if (protocols != null) {
                    t = t.protocols(protocols.toArray(String[]::new));
                }
                return t;
            });
        }
        return b;
    }

    private static ReqHelmeClient.Builder proxy(ReqHelmeClient.Builder builder, ReqHelmeProperties.Proxy proxy,
                                                String path) {
        if (proxy == null) {
            return builder;
        }
        if (Boolean.TRUE.equals(proxy.getDirect())) {
            if (proxy.getHost() != null) {
                throw new ReqHelmeConfigurationException(path + ": 'direct' and 'host' cannot both be set");
            }
            return builder.proxy(ProxySettings.direct());
        }
        if (proxy.getHost() != null) {
            if (proxy.getPort() == null) {
                throw new ReqHelmeConfigurationException(path + ".port is required with " + path + ".host");
            }
            return builder.proxy(ProxySettings.http(proxy.getHost(), proxy.getPort()));
        }
        return builder;
    }

    private static ReqHelmeClient.Builder redirects(ReqHelmeClient.Builder builder, ReqHelmeProperties.Redirects own,
                                                    ReqHelmeProperties.Redirects parent) {
        if (own == null || (own.getFollow() == null && own.getMaxRedirects() == null
                && own.getAllowCrossOrigin() == null && own.getAllowHttpsToHttp() == null
                && own.getFollowUnsafeMethods() == null)) {
            return builder;
        }
        boolean follow = first(own.getFollow(), parent == null ? null : parent.getFollow(), false);
        if (!follow) {
            return builder.redirects(RedirectPolicy.NONE);
        }
        RedirectPolicy defaults = RedirectPolicy.standard();
        return builder.redirects(new RedirectPolicy(true,
                first(own.getMaxRedirects(), parent == null ? null : parent.getMaxRedirects(), defaults.maxRedirects()),
                first(own.getAllowCrossOrigin(), parent == null ? null : parent.getAllowCrossOrigin(),
                        defaults.allowCrossOrigin()),
                first(own.getAllowHttpsToHttp(), parent == null ? null : parent.getAllowHttpsToHttp(),
                        defaults.allowHttpsToHttp()),
                first(own.getFollowUnsafeMethods(), parent == null ? null : parent.getFollowUnsafeMethods(),
                        defaults.followUnsafeMethods()),
                Set.of()));
    }

    private static ReqHelmeClient.Builder logging(ReqHelmeClient.Builder builder, ReqHelmeProperties.Logging own,
                                                  ReqHelmeProperties.Logging parent) {
        if (own == null || (own.getEnabled() == null && own.getFormat() == null && own.getDetail() == null
                && own.getSlowThreshold() == null)) {
            return builder;
        }
        boolean enabled = first(own.getEnabled(), parent == null ? null : parent.getEnabled(), false);
        if (!enabled) {
            return builder.logging(null);
        }
        LoggingOptions defaults = LoggingOptions.defaults();
        return builder.logging(defaults
                .format(first(own.getFormat(), parent == null ? null : parent.getFormat(), defaults.format()))
                .detail(first(own.getDetail(), parent == null ? null : parent.getDetail(), defaults.detail()))
                .slowThreshold(first(own.getSlowThreshold(), parent == null ? null : parent.getSlowThreshold(),
                        null)));
    }

    private static <T> T first(T own, T parent, T fallback) {
        return own != null ? own : parent != null ? parent : fallback;
    }

    private ReqHelmeClient.Builder jsonMapper(ReqHelmeClient.Builder builder, String beanName, String path) {
        ClassLoader classLoader = getClass().getClassLoader();
        if (!ClassUtils.isPresent("io.github.reqhelme.jackson.ReqHelmeJackson", classLoader)) {
            throw new ReqHelmeConfigurationException(path + " requires the reqhelme-jackson module");
        }
        return JacksonSupport.useMapper(builder, bean(beanName, JacksonSupport.mapperType(), path));
    }

    private <T> T bean(String name, Class<T> type, String path) {
        try {
            return beanFactory.getBean(name, type);
        } catch (BeansException e) {
            throw new ReqHelmeConfigurationException(path + " references bean '" + name + "', which is not an available "
                    + type.getSimpleName() + " bean", e);
        }
    }
}
