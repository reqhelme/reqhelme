package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExceptionHandlersTest {

    static final class Mapped extends RuntimeException {
        final String by;

        Mapped(String by) {
            super(by);
            this.by = by;
        }
    }

    private static ExceptionMapper<Throwable> tag(String by) {
        return (e, ctx) -> new Mapped(by);
    }

    private static RequestContext context(String uri, String client, HttpMethod method, String template) {
        return new RequestContext() {
            public String requestId() { return "r1"; }
            public String clientName() { return client; }
            public HttpMethod method() { return method; }
            public URI uri() { return URI.create(uri); }
            public String uriTemplate() { return template; }
            public String host() { return URI.create(uri).getHost(); }
            public ExecutionPhase phase() { return ExecutionPhase.AWAIT_RESPONSE; }
            public Duration elapsed() { return Duration.ZERO; }
            public Duration remaining() { return Duration.ZERO; }
            public int responseStatus() { return -1; }
            public Map<String, Object> attributes() { return Map.of(); }
        };
    }

    private static ReqHelmeTimeoutException timeout() {
        return new ReqHelmeTimeoutException(TimeoutKind.TOTAL, null, null, "r1", null, RemoteOutcome.UNKNOWN, null);
    }

    private static String resolvedBy(ExceptionHandlers handlers, Throwable failure, RequestContext context) {
        ExceptionHandlers.Registration registration = handlers.resolve(failure, context);
        return registration == null ? null : ((Mapped) registration.mapper().map(failure, context)).by;
    }

    @Test
    void scopePrecedence() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .global(ReqHelmeException.class, tag("global"))
                .host("api.pay.com", ReqHelmeException.class, tag("host"))
                .client("payments", ReqHelmeException.class, tag("client"))
                .endpoint(HttpMethod.POST, "/charges", ReqHelmeException.class, tag("endpoint"))
                .build();

        assertThat(resolvedBy(handlers, timeout(), context("https://api.pay.com/charges", "payments", HttpMethod.POST, "/charges")))
                .isEqualTo("endpoint");
        assertThat(resolvedBy(handlers, timeout(), context("https://api.pay.com/x", "payments", HttpMethod.GET, "/x")))
                .isEqualTo("client");
        assertThat(resolvedBy(handlers, timeout(), context("https://api.pay.com/x", "other", HttpMethod.GET, "/x")))
                .isEqualTo("host");
        assertThat(resolvedBy(handlers, timeout(), context("https://elsewhere.com/x", "other", HttpMethod.GET, "/x")))
                .isEqualTo("global");
    }

    @Test
    void mostSpecificTypeWinsWithinAScope() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .global(RuntimeException.class, tag("runtime"))
                .global(ReqHelmeTimeoutException.class, tag("timeout"))
                .build();
        RequestContext ctx = context("https://a.com/", null, HttpMethod.GET, null);
        assertThat(resolvedBy(handlers, timeout(), ctx)).isEqualTo("timeout");
        assertThat(resolvedBy(handlers, new ReqHelmeException("x"), ctx)).isEqualTo("runtime");
    }

    @Test
    void hostMatchingIsNotSubstringBased() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .host("api.payment.com", ReqHelmeException.class, tag("host"))
                .build();
        assertThat(resolvedBy(handlers, timeout(), context("https://api.payment.com.evil.net/", null, HttpMethod.GET, null)))
                .isNull();
        assertThat(resolvedBy(handlers, timeout(), context("https://API.Payment.com./", null, HttpMethod.GET, null)))
                .isEqualTo("host");
    }

    @Test
    void wildcardMatchesSubdomainsOnly() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .host("*.payment.com", ReqHelmeException.class, tag("wild"))
                .build();
        assertThat(resolvedBy(handlers, timeout(), context("https://eu.payment.com/", null, HttpMethod.GET, null)))
                .isEqualTo("wild");
        assertThat(resolvedBy(handlers, timeout(), context("https://payment.com/", null, HttpMethod.GET, null))).isNull();
        assertThat(resolvedBy(handlers, timeout(), context("https://evilpayment.com/", null, HttpMethod.GET, null))).isNull();
    }

    @Test
    void originPatternChecksSchemeAndPort() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .host("https://api.pay.com", ReqHelmeException.class, tag("origin"))
                .build();
        assertThat(resolvedBy(handlers, timeout(), context("https://api.pay.com:443/x", null, HttpMethod.GET, null)))
                .isEqualTo("origin");
        assertThat(resolvedBy(handlers, timeout(), context("http://api.pay.com/x", null, HttpMethod.GET, null))).isNull();
        assertThat(resolvedBy(handlers, timeout(), context("https://api.pay.com:8443/x", null, HttpMethod.GET, null))).isNull();
    }

    @Test
    void cancellationIsOnlyMappedByExplicitHandlers() {
        ReqHelmeCancelledException cancelled = new ReqHelmeCancelledException(CancellationReason.CALLER, "r1",
                ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.UNKNOWN, null);
        RequestContext ctx = context("https://a.com/", null, HttpMethod.GET, null);

        ExceptionHandlers broad = ExceptionHandlers.builder().global(RuntimeException.class, tag("broad")).build();
        assertThat(broad.resolve(cancelled, ctx)).isNull();

        ExceptionHandlers explicit = ExceptionHandlers.builder()
                .global(ReqHelmeCancelledException.class, tag("explicit")).build();
        assertThat(resolvedBy(explicit, cancelled, ctx)).isEqualTo("explicit");
    }

    @Test
    void duplicateRegistrationsAreRejected() {
        assertThatThrownBy(() -> ExceptionHandlers.builder()
                .host("api.pay.com", ReqHelmeException.class, tag("a"))
                .host("API.PAY.COM", ReqHelmeException.class, tag("b"))
                .build())
                .isInstanceOf(ReqHelmeConfigurationException.class);
    }

    @ReqHelmeAdvice(hosts = {"api.pay.com", "api.billing.com"})
    public static final class PaymentAdvice {
        @ReqHelmeExceptionHandler
        public RuntimeException onTimeout(ReqHelmeTimeoutException e, RequestContext context) {
            return new Mapped("advice:" + context.host());
        }
    }

    @Test
    void adviceRegistersHostScopedHandlers() {
        ExceptionHandlers handlers = ExceptionHandlers.builder().advice(new PaymentAdvice()).build();
        assertThat(resolvedBy(handlers, timeout(), context("https://api.billing.com/", null, HttpMethod.GET, null)))
                .isEqualTo("advice:api.billing.com");
        assertThat(handlers.resolve(timeout(), context("https://x.com/", null, HttpMethod.GET, null))).isNull();
    }

    @Test
    void overridesReplaceTheSameScopeAndType() {
        ExceptionHandlers library = ExceptionHandlers.builder()
                .global(ReqHelmeException.class, tag("library"))
                .host("API.Pay.com", ReqHelmeException.class, tag("library-host"))
                .client("payments", ReqHelmeException.class, tag("library-client"))
                .build();
        ExceptionHandlers application = ExceptionHandlers.builder()
                .global(ReqHelmeException.class, tag("application"))
                .host("api.pay.com", ReqHelmeException.class, tag("application-host"))
                .build();

        ExceptionHandlers combined = library.overriddenBy(application);

        assertThat(combined.registrations()).hasSize(3);
        assertThat(resolvedBy(combined, timeout(), context("https://other.com/", null, HttpMethod.GET, null)))
                .isEqualTo("application");
        assertThat(resolvedBy(combined, timeout(), context("https://api.pay.com/", null, HttpMethod.GET, null)))
                .isEqualTo("application-host");
        assertThat(resolvedBy(combined, timeout(), context("https://api.pay.com/", "payments", HttpMethod.GET, null)))
                .isEqualTo("library-client");
    }

    @Test
    void clientAndEndpointAcceptSingleArgumentMappers() {
        ExceptionHandlers handlers = ExceptionHandlers.builder()
                .client("payments", ReqHelmeException.class, e -> new Mapped("client"))
                .endpoint(HttpMethod.POST, "/charges", ReqHelmeException.class, e -> new Mapped("endpoint"))
                .build();
        assertThat(resolvedBy(handlers, timeout(), context("https://pay.com/charges", "payments", HttpMethod.POST, "/charges")))
                .isEqualTo("endpoint");
        assertThat(resolvedBy(handlers, timeout(), context("https://pay.com/refunds", "payments", HttpMethod.POST, "/refunds")))
                .isEqualTo("client");
    }
}
