package io.github.reqhelme.examples.e2e;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Automated part of examples/SCENARIOS.md. Each test resets the downstream state first, calls the
 * demo service over HTTP and checks both its answer and what really reached the downstream service.
 */
class ScenarioCatalogTest {

    private static ExampleEnvironment env;

    @BeforeAll
    static void start() {
        env = new ExampleEnvironment();
    }

    @AfterAll
    static void stop() {
        env.close();
    }

    @BeforeEach
    void reset() {
        env.resetDownstream();
    }

    @Test
    @DisplayName("BASIC-001 GET with URI variable into a record")
    void basicGet() {
        ExampleEnvironment.Reply reply = env.get("/demo/basic/customers/1");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.value()).containsEntry("name", "Aysel Mammadova");
        assertThat(env.counter("customers")).isEqualTo(1);
    }

    @Test
    @DisplayName("BASIC-006 template header, cookie and YAML default header reach the server")
    void headersAndCookies() {
        Map<String, Object> echo = env.get("/demo/basic/echo").value();
        assertThat(echo).containsEntry("tenant", "acme").containsEntry("query", "source=demo");
        assertThat(String.valueOf(echo.get("cookies"))).contains("session=local");
        assertThat((List<?>) echo.get("headers")).anySatisfy(h -> assertThat(h.toString()).isEqualToIgnoringCase("X-Client"));
    }

    @Test
    @DisplayName("ERR-001 404 is mapped to the application's CustomerNotFoundException")
    void notFoundMapping() {
        ExampleEnvironment.Reply reply = env.get("/demo/basic/customers/999");
        assertThat(reply.status()).isEqualTo(404);
        assertThat(String.valueOf(reply.body().get("detail"))).contains("Not found");
    }

    @Test
    @DisplayName("RES-001 retry: 503, 503, 200 is one logical request with three attempts")
    void retry() {
        ExampleEnvironment.Reply reply = env.get("/demo/resilience/retry/e2e");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(env.counter("faults.sequence.e2e")).isEqualTo(3);
    }

    @Test
    @DisplayName("TIME-001 hard deadline ends a slow call and is mapped to 503")
    void deadline() {
        ExampleEnvironment.Reply reply = env.get("/demo/timeouts/deadline?delayMs=3000&timeoutMs=400");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.elapsedMs()).isLessThan(2_000);
    }

    @Test
    @DisplayName("TIME-002 trickling body cannot outlive the total deadline")
    void trickle() {
        ExampleEnvironment.Reply reply = env.get("/demo/timeouts/trickle?timeoutMs=800");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.elapsedMs()).isLessThan(3_000);
    }

    @Test
    @DisplayName("RES-002 typed fallback replaces a 500")
    void fallback() {
        assertThat(env.get("/demo/resilience/fallback").value()).containsEntry("fallback", true);
    }

    @Test
    @DisplayName("RES-005 dropped connection surfaces as a transport failure with unknown outcome")
    void connectionReset() {
        ExampleEnvironment.Reply reply = env.get("/demo/resilience/connection-reset");
        assertThat(reply.status()).isEqualTo(502);
        assertThat(env.counter("faults.connection-reset")).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("AUTH-001/002 OAuth2 token fetched once and shared by concurrent calls")
    void oauth2() {
        assertThat(env.get("/demo/auth/oauth2").status()).isEqualTo(200);
        assertThat(env.get("/demo/auth/concurrent").status()).isEqualTo(200);
        assertThat(env.counter("auth.token")).isLessThanOrEqualTo(1);
        assertThat(env.counter("auth.protected")).isEqualTo(21);
    }

    @Test
    @DisplayName("AUTH-003 custom JSON login")
    void customLogin() {
        assertThat(env.get("/demo/auth/custom-login").value()).containsKey("subject");
        assertThat(env.counter("auth.login")).isLessThanOrEqualTo(1);
    }

    @Test
    @DisplayName("CACHE-001 cache-first: repeated GET does not reach the server")
    void cacheFirst() {
        env.get("/demo/cache/first");
        env.get("/demo/cache/first");
        assertThat(env.counter("cache.rates")).isLessThanOrEqualTo(1);
    }

    @Test
    @DisplayName("CACHE-003 cached fallback answers at the deadline when the server is slow")
    void cachedFallback() {
        ExampleEnvironment.Reply fresh = env.get("/demo/cache/fallback");
        assertThat(fresh.status()).isEqualTo(200);
        env.downstreamMode("rates", "slow");
        ExampleEnvironment.Reply recovered = env.get("/demo/cache/fallback");
        assertThat(recovered.status()).isEqualTo(200);
        assertThat(recovered.value().get("version")).isEqualTo(fresh.value().get("version"));
        assertThat(recovered.elapsedMs()).isLessThan(2_500);
    }

    @Test
    @DisplayName("CACHE-004 revalidation: stale entry confirmed with 304")
    void revalidation() {
        env.get("/demo/cache/revalidate/3");
        env.get("/demo/cache/revalidate/3");
        assertThat(env.counter("customers.not-modified")).isEqualTo(1);
    }

    @Test
    @DisplayName("CACHE-005 deduplication: ten identical concurrent GETs, one downstream call")
    void deduplication() {
        assertThat(env.get("/demo/cache/deduplicate").status()).isEqualTo(200);
        assertThat(env.counter("cache.shared")).isEqualTo(1);
    }

    @Test
    @DisplayName("ORCH-003 parallel: optional slow step stopped at the group deadline")
    void parallel() {
        ExampleEnvironment.Reply reply = env.get("/demo/orchestration/parallel?slowMs=3000");
        assertThat(reply.value()).containsKeys("customer-1", "customer-2");
        assertThat(reply.value().get("slow")).isIn("CANCELLED", "FAILED");
        assertThat(reply.elapsedMs()).isLessThan(2_500);
    }

    @Test
    @DisplayName("ORCH-004 per-key ordering")
    @SuppressWarnings("unchecked")
    void ordered() {
        List<String> order = (List<String>) env.get("/demo/orchestration/ordered").body().get("value");
        assertThat(order).containsExactly("account-42#1", "account-42#2", "account-42#3", "account-42#4",
                "account-42#5");
    }

    @Test
    @DisplayName("REMOTE-001 202 operation polled to completion")
    void remoteOperation() {
        ExampleEnvironment.Reply reply = env.get("/demo/remote/operation?pollsUntilDone=3");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(env.counter("operations.poll")).isEqualTo(3);
    }

    @Test
    @DisplayName("REMOTE-002 unknown payment outcome reconciled, never paid twice")
    void reconciliation() {
        ExampleEnvironment.Reply reply = env.get("/demo/remote/reconciliation");
        assertThat(reply.value()).containsEntry("path", "RECONCILED");
        assertThat(env.counter("payments.submit")).isEqualTo(1);
    }

    @Test
    @DisplayName("STREAM-001 SSE events delivered, idle limit stops a stalled stream")
    @SuppressWarnings("unchecked")
    void streaming() {
        Map<String, Object> complete = env.get("/demo/streaming/sse?count=5&delayMs=50&idleMs=2000").value();
        assertThat((List<String>) complete.get("events")).hasSize(5);
        Map<String, Object> stalled = env.get("/demo/streaming/sse?count=5&delayMs=1500&idleMs=300").value();
        assertThat(stalled).containsEntry("stoppedBy", "STREAM_IDLE");
    }

    @Test
    @DisplayName("ROUTE-001 refused primary endpoint: failover and ejection")
    void loadBalancing() {
        ExampleEnvironment.Reply reply = env.get("/demo/routing/load-balancer");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.value()).containsEntry("primaryEjected", true);
    }

    @Test
    @DisplayName("ROUTE-002 hedged request answered by the second copy")
    void hedging() {
        ExampleEnvironment.Reply reply = env.get("/demo/routing/hedging");
        assertThat(reply.value()).containsEntry("call", 2);
        assertThat(reply.elapsedMs()).isLessThan(1_500);
    }

    @Test
    @DisplayName("OBS-001 dashboard counts the requests of this run")
    void dashboard() {
        env.get("/demo/basic/customers/1");
        ExampleEnvironment.Reply overview = env.demo("GET", "/reqhelme/api/overview");
        assertThat(overview.status()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> total = (Map<String, Object>) overview.body().get("total");
        assertThat(((Number) total.get("count")).intValue()).isPositive();
    }
}
