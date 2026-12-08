package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.auth.RejectedTokenPolicy;
import io.github.reqhelme.client.observe.LogFormat;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.client.observe.LoggingOptions;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code reqhelme.*} properties. Every property is optional. {@code defaults} apply to all managed
 * clients; {@code clients.<name>} override individual values. Unset values ({@code null}) inherit,
 * while an explicit {@code false}, {@code 0} or empty value overrides.
 *
 * <pre>
 * reqhelme:
 *   defaults:
 *     timeout: 5s
 *   clients:
 *     payment-service:
 *       base-url: https://payment.example.com
 *       timeout: 2s
 *       ssl:
 *         bundle: payment-api
 * </pre>
 *
 * Downstream URLs may live anywhere in the application's own configuration; this namespace is
 * never required.
 */
@ConfigurationProperties("reqhelme")
public class ReqHelmeProperties {

    /** Defaults for every managed client. */
    private Client defaults = new Client();

    /** Named clients, available as beans qualified by their name and through {@link ReqHelmeClients}. */
    private Map<String, Client> clients = new LinkedHashMap<>();

    /** Where {@code cache(...)} and {@code cacheFallback(...)} store responses for managed clients. */
    private Cache cache = new Cache();

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache;
    }

    /** Response storage. Without {@code spring-cache} each client keeps a bounded in-memory cache. */
    public static class Cache {

        /** Name of a cache in the application's Spring {@code CacheManager} to store responses in. */
        private String springCache;

        /**
         * Whether other application instances read the same cache (Redis, Hazelcast, ...); responses
         * marked {@code Cache-Control: private} are then not stored.
         */
        private boolean shared;

        public String getSpringCache() {
            return springCache;
        }

        public void setSpringCache(String springCache) {
            this.springCache = springCache;
        }

        public boolean isShared() {
            return shared;
        }

        public void setShared(boolean shared) {
            this.shared = shared;
        }
    }

    public Client getDefaults() {
        return defaults;
    }

    public void setDefaults(Client defaults) {
        this.defaults = defaults;
    }

    public Map<String, Client> getClients() {
        return clients;
    }

    public void setClients(Map<String, Client> clients) {
        this.clients = clients;
    }

    /** Settings of one client (or the defaults). */
    public static class Client {

        /** Base URL for relative request URIs. Optional; absolute URIs always work. */
        private String baseUrl;

        /** Hard total deadline per request. */
        private Duration timeout;

        private Duration connectTimeout;

        /** Maximum gap between received response body chunks. */
        private Duration readInactivityTimeout;

        private Integer maxConcurrentRequests;

        private Integer maxQueuedRequests;

        /** Prefer HTTP/2 (with HTTP/1.1 fallback). */
        private Boolean http2;

        /** Responses with larger bodies fail. */
        private DataSize maxResponseBodySize;

        /** Default request headers. Credentials are not allowed in {@code defaults}, only per client. */
        private Map<String, String> headers;

        /** Name of a Jackson {@code JsonMapper}/{@code ObjectMapper} bean for JSON bodies. */
        private String jsonMapper;

        /** Name of an {@code Executor} bean for async requests. */
        private String executor;

        /**
         * Name of another entry in {@code reqhelme.clients} whose settings this client starts from
         * (named clients only). Its own settings then override or add to them.
         */
        private String extendsClient;

        /**
         * Name of an {@code HttpTransport} bean to use instead of the default transport, e.g. a
         * {@code MockHttp} in tests or the OkHttp transport. The application keeps ownership of it.
         */
        private String transport;

        /** Name of a {@code RuntimePolicies} bean whose overrides the client follows while running. */
        private String runtimePolicies;

        /** Names of {@code HeaderProvider} beans applied to every request of the client. */
        private List<String> headerProviders;

        /** Names of {@code ClientInterceptor} beans, in order. */
        private List<String> interceptors;

        /** Names of {@code RequestObserver} beans. */
        private List<String> observers;

        /** Name of an {@code ExceptionHandlers} bean registered for this client. */
        private String exceptionHandlers;

        private Ssl ssl = new Ssl();

        private Proxy proxy = new Proxy();

        private Redirects redirects = new Redirects();

        private Logging logging = new Logging();

        private Retry retry = new Retry();

        private CircuitBreaker circuitBreaker = new CircuitBreaker();

        private RateLimit rateLimit = new RateLimit();

        private Auth auth = new Auth();

        /** Concurrent sends per origin (scheme, host, port), counting retries and redirects. Off when unset. */
        private Integer maxConcurrentRequestsPerOrigin;

        private AdaptiveConcurrency adaptiveConcurrency = new AdaptiveConcurrency();

        private Hedging hedging = new Hedging();

        public Integer getMaxConcurrentRequestsPerOrigin() {
            return maxConcurrentRequestsPerOrigin;
        }

        public void setMaxConcurrentRequestsPerOrigin(Integer maxConcurrentRequestsPerOrigin) {
            this.maxConcurrentRequestsPerOrigin = maxConcurrentRequestsPerOrigin;
        }

        public AdaptiveConcurrency getAdaptiveConcurrency() {
            return adaptiveConcurrency;
        }

        public void setAdaptiveConcurrency(AdaptiveConcurrency adaptiveConcurrency) {
            this.adaptiveConcurrency = adaptiveConcurrency;
        }

        public Hedging getHedging() {
            return hedging;
        }

        public void setHedging(Hedging hedging) {
            this.hedging = hedging;
        }

        public Auth getAuth() {
            return auth;
        }

        public void setAuth(Auth auth) {
            this.auth = auth;
        }

        public Retry getRetry() {
            return retry;
        }

        public void setRetry(Retry retry) {
            this.retry = retry;
        }

        public CircuitBreaker getCircuitBreaker() {
            return circuitBreaker;
        }

        public void setCircuitBreaker(CircuitBreaker circuitBreaker) {
            this.circuitBreaker = circuitBreaker;
        }

        public RateLimit getRateLimit() {
            return rateLimit;
        }

        public void setRateLimit(RateLimit rateLimit) {
            this.rateLimit = rateLimit;
        }

        public Logging getLogging() {
            return logging;
        }

        public void setLogging(Logging logging) {
            this.logging = logging;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadInactivityTimeout() {
            return readInactivityTimeout;
        }

        public void setReadInactivityTimeout(Duration readInactivityTimeout) {
            this.readInactivityTimeout = readInactivityTimeout;
        }

        public Integer getMaxConcurrentRequests() {
            return maxConcurrentRequests;
        }

        public void setMaxConcurrentRequests(Integer maxConcurrentRequests) {
            this.maxConcurrentRequests = maxConcurrentRequests;
        }

        public Integer getMaxQueuedRequests() {
            return maxQueuedRequests;
        }

        public void setMaxQueuedRequests(Integer maxQueuedRequests) {
            this.maxQueuedRequests = maxQueuedRequests;
        }

        public Boolean getHttp2() {
            return http2;
        }

        public void setHttp2(Boolean http2) {
            this.http2 = http2;
        }

        public DataSize getMaxResponseBodySize() {
            return maxResponseBodySize;
        }

        public void setMaxResponseBodySize(DataSize maxResponseBodySize) {
            this.maxResponseBodySize = maxResponseBodySize;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers;
        }

        public String getJsonMapper() {
            return jsonMapper;
        }

        public void setJsonMapper(String jsonMapper) {
            this.jsonMapper = jsonMapper;
        }

        public String getExecutor() {
            return executor;
        }

        public void setExecutor(String executor) {
            this.executor = executor;
        }

        public String getExtends() {
            return extendsClient;
        }

        public void setExtends(String extendsClient) {
            this.extendsClient = extendsClient;
        }

        public String getTransport() {
            return transport;
        }

        public void setTransport(String transport) {
            this.transport = transport;
        }

        public String getRuntimePolicies() {
            return runtimePolicies;
        }

        public void setRuntimePolicies(String runtimePolicies) {
            this.runtimePolicies = runtimePolicies;
        }

        public List<String> getHeaderProviders() {
            return headerProviders;
        }

        public void setHeaderProviders(List<String> headerProviders) {
            this.headerProviders = headerProviders;
        }

        public List<String> getInterceptors() {
            return interceptors;
        }

        public void setInterceptors(List<String> interceptors) {
            this.interceptors = interceptors;
        }

        public List<String> getObservers() {
            return observers;
        }

        public void setObservers(List<String> observers) {
            this.observers = observers;
        }

        public String getExceptionHandlers() {
            return exceptionHandlers;
        }

        public void setExceptionHandlers(String exceptionHandlers) {
            this.exceptionHandlers = exceptionHandlers;
        }

        public Ssl getSsl() {
            return ssl;
        }

        public void setSsl(Ssl ssl) {
            this.ssl = ssl;
        }

        public Proxy getProxy() {
            return proxy;
        }

        public void setProxy(Proxy proxy) {
            this.proxy = proxy;
        }

        public Redirects getRedirects() {
            return redirects;
        }

        public void setRedirects(Redirects redirects) {
            this.redirects = redirects;
        }
    }

    /** TLS settings. Verification is on unless explicitly disabled. */
    public static class Ssl {

        /** Name of a Spring Boot SSL bundle ({@code spring.ssl.bundle.*}). */
        private String bundle;

        /** Set to false only for controlled environments: accepts any certificate. */
        private Boolean verifyCertificates;

        /** Set to false only for controlled environments: skips host name matching. */
        private Boolean verifyHostname;

        /** Enabled protocols, e.g. TLSv1.3. */
        private List<String> protocols;

        public String getBundle() {
            return bundle;
        }

        public void setBundle(String bundle) {
            this.bundle = bundle;
        }

        public Boolean getVerifyCertificates() {
            return verifyCertificates;
        }

        public void setVerifyCertificates(Boolean verifyCertificates) {
            this.verifyCertificates = verifyCertificates;
        }

        public Boolean getVerifyHostname() {
            return verifyHostname;
        }

        public void setVerifyHostname(Boolean verifyHostname) {
            this.verifyHostname = verifyHostname;
        }

        public List<String> getProtocols() {
            return protocols;
        }

        public void setProtocols(List<String> protocols) {
            this.protocols = protocols;
        }
    }

    /** HTTP proxy. Without settings the JVM proxy configuration applies. */
    public static class Proxy {

        private String host;

        private Integer port;

        /** Connect directly, ignoring inherited and JVM proxies. */
        private Boolean direct;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public Integer getPort() {
            return port;
        }

        public void setPort(Integer port) {
            this.port = port;
        }

        public Boolean getDirect() {
            return direct;
        }

        public void setDirect(Boolean direct) {
            this.direct = direct;
        }
    }

    /** Request summary logging. Off unless enabled; headers are redacted and bodies are never logged. */
    public static class Logging {

        private Boolean enabled;

        /** table, tree, compact, json or pretty-json. */
        private LogFormat format;

        /** basic or headers. */
        private LoggingOptions.Detail detail;

        /** Only successful requests slower than this are logged; failures are always logged. */
        private Duration slowThreshold;

        /** Share of fast successful requests that are logged, 0.0 to 1.0; failures are always logged. */
        private Double successSampleRate;

        public Double getSuccessSampleRate() {
            return successSampleRate;
        }

        public void setSuccessSampleRate(Double successSampleRate) {
            this.successSampleRate = successSampleRate;
        }

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public LogFormat getFormat() {
            return format;
        }

        public void setFormat(LogFormat format) {
            this.format = format;
        }

        public LoggingOptions.Detail getDetail() {
            return detail;
        }

        public void setDetail(LoggingOptions.Detail detail) {
            this.detail = detail;
        }

        public Duration getSlowThreshold() {
            return slowThreshold;
        }

        public void setSlowThreshold(Duration slowThreshold) {
            this.slowThreshold = slowThreshold;
        }
    }

    /**
     * Authentication for one client. Use exactly one of {@code provider}, {@code bearer-token},
     * {@code basic} or {@code oauth2}. Keep secrets in environment variables or a secret store and
     * reference them with placeholders. Not allowed in {@code reqhelme.defaults}.
     */
    public static class Auth {

        /** Name of an {@code AuthProvider} bean. */
        private String provider;

        private String bearerToken;

        private Basic basic = new Basic();

        private OAuth2 oauth2 = new OAuth2();

        /** Hosts that receive the credentials; default is the client's base URL origin. */
        private List<String> hosts;

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getBearerToken() {
            return bearerToken;
        }

        public void setBearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
        }

        public Basic getBasic() {
            return basic;
        }

        public void setBasic(Basic basic) {
            this.basic = basic;
        }

        public OAuth2 getOauth2() {
            return oauth2;
        }

        public void setOauth2(OAuth2 oauth2) {
            this.oauth2 = oauth2;
        }

        public List<String> getHosts() {
            return hosts;
        }

        public void setHosts(List<String> hosts) {
            this.hosts = hosts;
        }

        boolean isConfigured() {
            return provider != null || bearerToken != null || basic.getUsername() != null
                    || oauth2.getTokenUri() != null;
        }
    }

    /** HTTP Basic credentials. */
    public static class Basic {

        private String username;

        private String password;

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }

    /** OAuth 2.0 client credentials. Tokens are cached and refreshed automatically. */
    public static class OAuth2 {

        private String tokenUri;

        private String clientId;

        private String clientSecret;

        private List<String> scopes;

        private String audience;

        /**
         * Name of a Spring cache (e.g. Redis-backed) through which application instances share the
         * access token. Requires a unique {@code CacheManager} bean.
         */
        private String sharedCache;

        /** Key in the shared cache; defaults to a hash of token URI, client id, scopes and audience. */
        private String sharedCacheKey;

        /**
         * What to do when the API rejects the cached token: {@code refresh-and-retry} (default) gets a
         * new token and replays the request once, {@code refresh} gets a new token for the next
         * requests and fails this one, {@code fail} keeps the token and fails.
         */
        private RejectedTokenPolicy onRejectedToken;

        /** Response statuses that mean the token was rejected; default {@code [401]}. */
        private List<Integer> rejectedTokenStatuses;

        public String getTokenUri() {
            return tokenUri;
        }

        public void setTokenUri(String tokenUri) {
            this.tokenUri = tokenUri;
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public List<String> getScopes() {
            return scopes;
        }

        public void setScopes(List<String> scopes) {
            this.scopes = scopes;
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }

        public String getSharedCache() {
            return sharedCache;
        }

        public void setSharedCache(String sharedCache) {
            this.sharedCache = sharedCache;
        }

        public String getSharedCacheKey() {
            return sharedCacheKey;
        }

        public void setSharedCacheKey(String sharedCacheKey) {
            this.sharedCacheKey = sharedCacheKey;
        }

        public RejectedTokenPolicy getOnRejectedToken() {
            return onRejectedToken;
        }

        public void setOnRejectedToken(RejectedTokenPolicy onRejectedToken) {
            this.onRejectedToken = onRejectedToken;
        }

        public List<Integer> getRejectedTokenStatuses() {
            return rejectedTokenStatuses;
        }

        public void setRejectedTokenStatuses(List<Integer> rejectedTokenStatuses) {
            this.rejectedTokenStatuses = rejectedTokenStatuses;
        }
    }

    /** Retries; off unless enabled. Unsafe requests are only retried when they provably were not sent. */
    public static class Retry {

        private Boolean enabled;

        /** Total attempts including the first. */
        private Integer maxAttempts;

        private Duration initialBackoff;

        private Duration maxBackoff;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public Integer getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(Integer maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getInitialBackoff() {
            return initialBackoff;
        }

        public void setInitialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }
    }

    /** Circuit breaker; off unless enabled. */
    public static class CircuitBreaker {

        private Boolean enabled;

        /** Percent of failed calls that opens the breaker. */
        private Integer failureRateThreshold;

        /** Recent calls considered. */
        private Integer windowSize;

        /** Calls needed before the failure rate is evaluated. */
        private Integer minimumCalls;

        private Duration openDuration;

        /** Trial calls while half-open. */
        private Integer halfOpenCalls;

        /** client (default) or origin. */
        private CircuitBreakerPolicy.Scope scope;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public Integer getFailureRateThreshold() {
            return failureRateThreshold;
        }

        public void setFailureRateThreshold(Integer failureRateThreshold) {
            this.failureRateThreshold = failureRateThreshold;
        }

        public Integer getWindowSize() {
            return windowSize;
        }

        public void setWindowSize(Integer windowSize) {
            this.windowSize = windowSize;
        }

        public Integer getMinimumCalls() {
            return minimumCalls;
        }

        public void setMinimumCalls(Integer minimumCalls) {
            this.minimumCalls = minimumCalls;
        }

        public Duration getOpenDuration() {
            return openDuration;
        }

        public void setOpenDuration(Duration openDuration) {
            this.openDuration = openDuration;
        }

        public Integer getHalfOpenCalls() {
            return halfOpenCalls;
        }

        public void setHalfOpenCalls(Integer halfOpenCalls) {
            this.halfOpenCalls = halfOpenCalls;
        }

        public CircuitBreakerPolicy.Scope getScope() {
            return scope;
        }

        public void setScope(CircuitBreakerPolicy.Scope scope) {
            this.scope = scope;
        }
    }

    /** Client-side rate limit; off unless both values are set. */
    public static class RateLimit {

        private Integer permits;

        private Duration period;

        public Integer getPermits() {
            return permits;
        }

        public void setPermits(Integer permits) {
            this.permits = permits;
        }

        public Duration getPeriod() {
            return period;
        }

        public void setPeriod(Duration period) {
            this.period = period;
        }
    }

    /** Concurrency limit that follows the downstream service. Off unless enabled. */
    public static class AdaptiveConcurrency {

        private Boolean enabled;

        private Integer minLimit;

        private Integer initialLimit;

        private Integer maxLimit;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public Integer getMinLimit() {
            return minLimit;
        }

        public void setMinLimit(Integer minLimit) {
            this.minLimit = minLimit;
        }

        public Integer getInitialLimit() {
            return initialLimit;
        }

        public void setInitialLimit(Integer initialLimit) {
            this.initialLimit = initialLimit;
        }

        public Integer getMaxLimit() {
            return maxLimit;
        }

        public void setMaxLimit(Integer maxLimit) {
            this.maxLimit = maxLimit;
        }
    }

    /** Hedged requests for replay-safe calls. Off unless a delay is set. */
    public static class Hedging {

        /** Wait this long for a response before sending another copy. */
        private Duration delay;

        /** Extra copies per request (default 1). */
        private Integer maxHedges;

        public Duration getDelay() {
            return delay;
        }

        public void setDelay(Duration delay) {
            this.delay = delay;
        }

        public Integer getMaxHedges() {
            return maxHedges;
        }

        public void setMaxHedges(Integer maxHedges) {
            this.maxHedges = maxHedges;
        }
    }

    /** Redirect handling. Not followed unless enabled. */
    public static class Redirects {

        private Boolean follow;

        private Integer maxRedirects;

        private Boolean allowCrossOrigin;

        private Boolean allowHttpsToHttp;

        private Boolean followUnsafeMethods;

        public Boolean getFollow() {
            return follow;
        }

        public void setFollow(Boolean follow) {
            this.follow = follow;
        }

        public Integer getMaxRedirects() {
            return maxRedirects;
        }

        public void setMaxRedirects(Integer maxRedirects) {
            this.maxRedirects = maxRedirects;
        }

        public Boolean getAllowCrossOrigin() {
            return allowCrossOrigin;
        }

        public void setAllowCrossOrigin(Boolean allowCrossOrigin) {
            this.allowCrossOrigin = allowCrossOrigin;
        }

        public Boolean getAllowHttpsToHttp() {
            return allowHttpsToHttp;
        }

        public void setAllowHttpsToHttp(Boolean allowHttpsToHttp) {
            this.allowHttpsToHttp = allowHttpsToHttp;
        }

        public Boolean getFollowUnsafeMethods() {
            return followUnsafeMethods;
        }

        public void setFollowUnsafeMethods(Boolean followUnsafeMethods) {
            this.followUnsafeMethods = followUnsafeMethods;
        }
    }
}
