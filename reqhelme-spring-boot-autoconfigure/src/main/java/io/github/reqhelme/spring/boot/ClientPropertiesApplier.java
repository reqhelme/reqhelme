package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.RedirectPolicy;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.auth.OAuth2ClientCredentials;
import io.github.reqhelme.client.auth.TokenCacheOptions;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.client.interceptor.HeaderProvider;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.resilience.AdaptiveConcurrencyPolicy;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.resilience.RateLimitPolicy;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.resilience.RuntimePolicies;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.util.ClassUtils;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Applies {@link ReqHelmeProperties.Client} values to a builder; unset values are left untouched. */
final class ClientPropertiesApplier {

    private static final String API_KEY_HEADER = "x-api-key";
    private static final String KEY_DIGEST = "SHA-256";
    private static final String SHARED_TOKEN_KEY_PREFIX = "reqhelme-token:";
    private static final String DEFAULTS_PATH = "reqhelme.defaults";
    private static final Duration TOKEN_REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private static final Set<String> CREDENTIAL_HEADERS =
            Stream.concat(HttpHeaders.CREDENTIAL_HEADER_KEYS.stream(), Stream.of(API_KEY_HEADER))
                    .collect(Collectors.toUnmodifiableSet());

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
        if (!allowCredentials && properties.getExtends() != null) {
            throw new ReqHelmeConfigurationException(path + ".extends is only supported on named clients");
        }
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
        if (properties.getTransport() != null) {
            b = b.transport(bean(properties.getTransport(), HttpTransport.class, path + ".transport"));
        }
        if (properties.getRuntimePolicies() != null) {
            b = b.runtimePolicies(bean(properties.getRuntimePolicies(), RuntimePolicies.class,
                    path + ".runtime-policies"));
        }
        if (properties.getHeaderProviders() != null) {
            for (String name : properties.getHeaderProviders()) {
                b = b.headerProvider(bean(name, HeaderProvider.class, path + ".header-providers"));
            }
        }
        if (properties.getInterceptors() != null) {
            for (String name : properties.getInterceptors()) {
                b = b.requestInterceptor(bean(name, ClientInterceptor.class, path + ".interceptors"));
            }
        }
        if (properties.getObservers() != null) {
            for (String name : properties.getObservers()) {
                b = b.observer(bean(name, RequestObserver.class, path + ".observers"));
            }
        }
        if (properties.getExceptionHandlers() != null) {
            b = b.exceptionHandlers(bean(properties.getExceptionHandlers(), ExceptionHandlers.class,
                    path + ".exception-handlers"));
        }
        b = ssl(b, properties.getSsl(), path + ".ssl");
        b = proxy(b, properties.getProxy(), path + ".proxy");
        b = redirects(b, properties.getRedirects(), parent == null ? null : parent.getRedirects());
        b = logging(b, properties.getLogging(), parent == null ? null : parent.getLogging());
        b = retry(b, properties.getRetry(), parent == null ? null : parent.getRetry());
        b = circuitBreaker(b, properties.getCircuitBreaker(), parent == null ? null : parent.getCircuitBreaker());
        b = rateLimit(b, properties.getRateLimit(), parent == null ? null : parent.getRateLimit(), path);
        b = auth(b, properties, parent, path, allowCredentials);
        if (properties.getMaxConcurrentRequestsPerOrigin() != null) {
            b = b.maxConcurrentRequestsPerOrigin(properties.getMaxConcurrentRequestsPerOrigin());
        }
        b = adaptiveConcurrency(b, properties.getAdaptiveConcurrency(),
                parent == null ? null : parent.getAdaptiveConcurrency());
        b = hedging(b, properties.getHedging(), parent == null ? null : parent.getHedging());
        return b;
    }

    private static ReqHelmeClient.Builder adaptiveConcurrency(ReqHelmeClient.Builder builder,
                                                              ReqHelmeProperties.AdaptiveConcurrency own,
                                                              ReqHelmeProperties.AdaptiveConcurrency parent) {
        if (own == null || (own.getEnabled() == null && own.getMinLimit() == null && own.getInitialLimit() == null
                && own.getMaxLimit() == null)) {
            return builder;
        }
        if (!first(own.getEnabled(), parent == null ? null : parent.getEnabled(), false)) {
            return builder.adaptiveConcurrency(null);
        }
        AdaptiveConcurrencyPolicy d = AdaptiveConcurrencyPolicy.defaults();
        return builder.adaptiveConcurrency(d.withLimits(
                first(own.getMinLimit(), parent == null ? null : parent.getMinLimit(), d.minLimit()),
                first(own.getInitialLimit(), parent == null ? null : parent.getInitialLimit(), d.initialLimit()),
                first(own.getMaxLimit(), parent == null ? null : parent.getMaxLimit(), d.maxLimit())));
    }

    private static ReqHelmeClient.Builder hedging(ReqHelmeClient.Builder builder, ReqHelmeProperties.Hedging own,
                                                  ReqHelmeProperties.Hedging parent) {
        if (own == null || (own.getDelay() == null && own.getMaxHedges() == null)) {
            return builder;
        }
        Duration delay = first(own.getDelay(), parent == null ? null : parent.getDelay(), null);
        if (delay == null) {
            return builder;
        }
        int maxHedges = first(own.getMaxHedges(), parent == null ? null : parent.getMaxHedges(), 1);
        return builder.hedging(HedgePolicy.after(delay).withMaxHedges(maxHedges));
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
                && own.getSlowThreshold() == null && own.getSuccessSampleRate() == null)) {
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
                        null))
                .sampleSuccesses(first(own.getSuccessSampleRate(),
                        parent == null ? null : parent.getSuccessSampleRate(), 1.0)));
    }

    private static ReqHelmeClient.Builder retry(ReqHelmeClient.Builder builder, ReqHelmeProperties.Retry own,
                                                ReqHelmeProperties.Retry parent) {
        if (own == null || (own.getEnabled() == null && own.getMaxAttempts() == null
                && own.getInitialBackoff() == null && own.getMaxBackoff() == null)) {
            return builder;
        }
        if (!first(own.getEnabled(), parent == null ? null : parent.getEnabled(), false)) {
            return builder.retry(RetryPolicy.NONE);
        }
        RetryPolicy defaults = RetryPolicy.defaults();
        return builder.retry(defaults
                .maxAttempts(first(own.getMaxAttempts(), parent == null ? null : parent.getMaxAttempts(),
                        defaults.maxAttempts()))
                .backoff(first(own.getInitialBackoff(), parent == null ? null : parent.getInitialBackoff(),
                                defaults.initialBackoff()), defaults.multiplier(),
                        first(own.getMaxBackoff(), parent == null ? null : parent.getMaxBackoff(),
                                defaults.maxBackoff())));
    }

    private static ReqHelmeClient.Builder circuitBreaker(ReqHelmeClient.Builder builder,
                                                         ReqHelmeProperties.CircuitBreaker own,
                                                         ReqHelmeProperties.CircuitBreaker parent) {
        if (own == null || (own.getEnabled() == null && own.getFailureRateThreshold() == null
                && own.getWindowSize() == null && own.getMinimumCalls() == null && own.getOpenDuration() == null
                && own.getHalfOpenCalls() == null && own.getScope() == null)) {
            return builder;
        }
        if (!first(own.getEnabled(), parent == null ? null : parent.getEnabled(), false)) {
            return builder.circuitBreaker(null);
        }
        CircuitBreakerPolicy d = CircuitBreakerPolicy.defaults();
        return builder.circuitBreaker(d
                .failureRateThreshold(first(own.getFailureRateThreshold(),
                        parent == null ? null : parent.getFailureRateThreshold(), d.failureRateThreshold()))
                .window(first(own.getWindowSize(), parent == null ? null : parent.getWindowSize(), d.windowSize()),
                        first(own.getMinimumCalls(), parent == null ? null : parent.getMinimumCalls(),
                                d.minimumCalls()))
                .openDuration(first(own.getOpenDuration(), parent == null ? null : parent.getOpenDuration(),
                        d.openDuration()))
                .halfOpenCalls(first(own.getHalfOpenCalls(), parent == null ? null : parent.getHalfOpenCalls(),
                        d.halfOpenCalls()))
                .scope(first(own.getScope(), parent == null ? null : parent.getScope(), d.scope())));
    }

    private static ReqHelmeClient.Builder rateLimit(ReqHelmeClient.Builder builder, ReqHelmeProperties.RateLimit own,
                                                    ReqHelmeProperties.RateLimit parent, String path) {
        if (own == null || (own.getPermits() == null && own.getPeriod() == null)) {
            return builder;
        }
        Integer permits = first(own.getPermits(), parent == null ? null : parent.getPermits(), null);
        Duration period = first(own.getPeriod(), parent == null ? null : parent.getPeriod(), null);
        if (permits == null || period == null) {
            throw new ReqHelmeConfigurationException(path + ".rate-limit needs both permits and period");
        }
        return builder.rateLimit(RateLimitPolicy.of(permits, period));
    }

    private ReqHelmeClient.Builder auth(ReqHelmeClient.Builder builder, ReqHelmeProperties.Client properties,
                                        ReqHelmeProperties.Client parent, String clientPath, boolean allowCredentials) {
        ReqHelmeProperties.Auth auth = properties.getAuth();
        String path = clientPath + ".auth";
        if (auth == null || !auth.isConfigured()) {
            return builder;
        }
        if (!allowCredentials) {
            throw new ReqHelmeConfigurationException(path + " cannot be a global default; configure it per client");
        }
        int kinds = (auth.getProvider() != null ? 1 : 0) + (auth.getBearerToken() != null ? 1 : 0)
                + (auth.getBasic().getUsername() != null ? 1 : 0) + (auth.getOauth2().getTokenUri() != null ? 1 : 0);
        if (kinds > 1) {
            throw new ReqHelmeConfigurationException(path + ": configure only one of provider, bearer-token, basic, oauth2");
        }
        AuthProvider provider;
        if (auth.getProvider() != null) {
            provider = bean(auth.getProvider(), AuthProvider.class, path + ".provider");
        } else if (auth.getBearerToken() != null) {
            provider = io.github.reqhelme.client.auth.Auth.bearer(auth.getBearerToken());
        } else if (auth.getBasic().getUsername() != null) {
            String password = auth.getBasic().getPassword();
            if (password == null) {
                throw new ReqHelmeConfigurationException(path + ".basic.password is required");
            }
            provider = io.github.reqhelme.client.auth.Auth.basic(auth.getBasic().getUsername(), password.toCharArray());
        } else {
            ReqHelmeProperties.OAuth2 oauth2 = auth.getOauth2();
            if (oauth2.getClientId() == null || oauth2.getClientSecret() == null) {
                throw new ReqHelmeConfigurationException(path + ".oauth2 needs client-id and client-secret");
            }
            OAuth2ClientCredentials.Builder source = OAuth2ClientCredentials.builder(URI.create(oauth2.getTokenUri()))
                    .clientId(oauth2.getClientId())
                    .clientSecret(oauth2.getClientSecret());
            if (oauth2.getScopes() != null) {
                source.scope(oauth2.getScopes().toArray(String[]::new));
            }
            if (oauth2.getAudience() != null) {
                source.audience(oauth2.getAudience());
            }
            source.client(tokenClient(properties, parent, clientPath));
            provider = oauth2.getSharedCache() == null
                    ? io.github.reqhelme.client.auth.Auth.tokens(source.build(), tokenOptions(oauth2, path))
                    : io.github.reqhelme.client.auth.Auth.sharedTokens(source.build(),
                            new SpringCacheTokenStore(sharedCache(oauth2.getSharedCache(), path + ".oauth2.shared-cache")),
                            oauth2.getSharedCacheKey() != null ? oauth2.getSharedCacheKey() : sharedCacheKey(oauth2),
                            tokenOptions(oauth2, path));
        }
        List<String> hosts = auth.getHosts();
        return hosts == null || hosts.isEmpty()
                ? builder.auth(provider)
                : builder.auth(provider, hosts.toArray(String[]::new));
    }

    private Cache sharedCache(String name, String path) {
        CacheManager manager = beanFactory.getBeanProvider(CacheManager.class).getIfUnique();
        if (manager == null) {
            throw new ReqHelmeConfigurationException(path + " needs a unique CacheManager bean");
        }
        Cache cache = manager.getCache(name);
        if (cache == null) {
            throw new ReqHelmeConfigurationException(path + ": CacheManager has no cache named '" + name + "'");
        }
        return cache;
    }

    /** Identifies the credential without containing the secret. */
    private static String sharedCacheKey(ReqHelmeProperties.OAuth2 oauth2) {
        String identity = String.join("|", oauth2.getTokenUri(), oauth2.getClientId(),
                oauth2.getScopes() == null ? "" : String.join(" ", oauth2.getScopes()),
                oauth2.getAudience() == null ? "" : oauth2.getAudience());
        try {
            byte[] digest = MessageDigest.getInstance(KEY_DIGEST).digest(identity.getBytes(StandardCharsets.UTF_8));
            return SHARED_TOKEN_KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(KEY_DIGEST + " is not available", e);
        }
    }

    /**
     * Client for the token endpoint: the same transport, TLS and proxy settings as the client itself
     * (inherited from {@code reqhelme.defaults} like the client's), without its authentication.
     */
    private ReqHelmeClient tokenClient(ReqHelmeProperties.Client properties, ReqHelmeProperties.Client parent,
                                       String clientPath) {
        String transport = properties.getTransport() != null ? properties.getTransport()
                : parent == null ? null : parent.getTransport();
        ReqHelmeClient.Builder b = ReqHelmeClient.builder().timeout(TOKEN_REQUEST_TIMEOUT);
        if (transport != null) {
            return b.transport(bean(transport, HttpTransport.class, clientPath + ".transport")).build();
        }
        if (parent != null) {
            b = ssl(b, parent.getSsl(), DEFAULTS_PATH + ".ssl");
            b = proxy(b, parent.getProxy(), DEFAULTS_PATH + ".proxy");
        }
        b = ssl(b, properties.getSsl(), clientPath + ".ssl");
        b = proxy(b, properties.getProxy(), clientPath + ".proxy");
        return b.build();
    }

    private static TokenCacheOptions tokenOptions(ReqHelmeProperties.OAuth2 oauth2, String path) {
        TokenCacheOptions options = TokenCacheOptions.defaults();
        if (oauth2.getOnRejectedToken() != null) {
            options = options.onRejectedToken(oauth2.getOnRejectedToken());
        }
        if (oauth2.getRejectedTokenStatuses() != null) {
            try {
                options = options.rejectionStatuses(
                        oauth2.getRejectedTokenStatuses().stream().mapToInt(Integer::intValue).toArray());
            } catch (IllegalArgumentException e) {
                throw new ReqHelmeConfigurationException(path + ".oauth2.rejected-token-statuses: " + e.getMessage(), e);
            }
        }
        return options;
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
