package io.github.reqhelme.examples.demo.controller;

import io.github.reqhelme.examples.demo.dto.DemoResult;
import io.github.reqhelme.examples.demo.service.AuthDemoService;
import io.github.reqhelme.examples.demo.service.BasicDemoService;
import io.github.reqhelme.examples.demo.service.CacheDemoService;
import io.github.reqhelme.examples.demo.service.OrchestrationDemoService;
import io.github.reqhelme.examples.demo.service.RemoteDemoService;
import io.github.reqhelme.examples.demo.service.ResilienceDemoService;
import io.github.reqhelme.examples.demo.service.RoutingDemoService;
import io.github.reqhelme.examples.demo.service.StreamingDemoService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * One endpoint per demonstrated feature. Each answers with a {@link DemoResult}; scenario ids refer
 * to examples/SCENARIOS.md and the requests in examples/requests.
 */
@RestController
@RequestMapping("/demo")
public class DemoController {

    private final BasicDemoService basic;
    private final ResilienceDemoService resilience;
    private final AuthDemoService auth;
    private final CacheDemoService cache;
    private final OrchestrationDemoService orchestration;
    private final RemoteDemoService remote;
    private final StreamingDemoService streaming;
    private final RoutingDemoService routing;

    public DemoController(BasicDemoService basic, ResilienceDemoService resilience, AuthDemoService auth,
                          CacheDemoService cache, OrchestrationDemoService orchestration, RemoteDemoService remote,
                          StreamingDemoService streaming, RoutingDemoService routing) {
        this.basic = basic;
        this.resilience = resilience;
        this.auth = auth;
        this.cache = cache;
        this.orchestration = orchestration;
        this.remote = remote;
        this.streaming = streaming;
        this.routing = routing;
    }

    @GetMapping("/basic/customers/{id}")
    public DemoResult customer(@PathVariable long id) {
        return basic.getCustomer(id);
    }

    @GetMapping("/basic/customers")
    public DemoResult customers(@RequestParam(defaultValue = "gold") String tier) {
        return basic.listCustomers(tier);
    }

    @PostMapping("/basic/customers")
    public DemoResult create(@RequestParam(defaultValue = "Nigar Ismayilova") String name) {
        return basic.createCustomer(name);
    }

    @PatchMapping("/basic/customers/{id}")
    public DemoResult patch(@PathVariable long id, @RequestParam(defaultValue = "platinum") String tier) {
        return basic.patchCustomer(id, tier);
    }

    @DeleteMapping("/basic/customers/{id}")
    public DemoResult delete(@PathVariable long id) {
        return basic.deleteCustomer(id);
    }

    @GetMapping("/basic/echo")
    public DemoResult echo() {
        return basic.echoWithHeadersAndCookies();
    }

    @GetMapping("/basic/absolute")
    public DemoResult absolute() {
        return basic.absoluteUrl();
    }

    @GetMapping("/basic/content-types")
    public DemoResult contentTypes() {
        return basic.binaryAndXml();
    }

    @GetMapping("/basic/upload")
    public DemoResult upload() {
        return basic.uploadAndForm();
    }

    @GetMapping("/async")
    public DemoResult async() {
        return basic.async();
    }

    @GetMapping("/timeouts/deadline")
    public DemoResult deadline(@RequestParam(defaultValue = "2000") long delayMs,
                               @RequestParam(defaultValue = "500") long timeoutMs) {
        return resilience.deadline(delayMs, timeoutMs);
    }

    @GetMapping("/timeouts/trickle")
    public DemoResult trickle(@RequestParam(defaultValue = "1000") long timeoutMs) {
        return resilience.trickle(timeoutMs);
    }

    @GetMapping("/resilience/retry/{sequence}")
    public DemoResult retry(@PathVariable String sequence) {
        return resilience.retry(sequence);
    }

    @GetMapping("/resilience/fallback")
    public DemoResult fallback() {
        return resilience.fallback();
    }

    @GetMapping("/resilience/circuit-breaker")
    public DemoResult circuitBreaker(@RequestParam(defaultValue = "10") int calls) {
        return resilience.circuitBreaker(calls);
    }

    @GetMapping("/resilience/retry-after")
    public DemoResult retryAfter() {
        return resilience.retryAfter();
    }

    @GetMapping("/resilience/connection-reset")
    public DemoResult connectionReset() {
        return resilience.connectionReset();
    }

    @GetMapping("/auth/oauth2")
    public DemoResult oauth2() {
        return auth.oauth2();
    }

    @GetMapping("/auth/concurrent")
    public DemoResult concurrentAuth() {
        return auth.concurrentTokenUse();
    }

    @GetMapping("/auth/custom-login")
    public DemoResult customLogin() {
        return auth.customLogin();
    }

    @GetMapping("/cache/first")
    public DemoResult cacheFirst() {
        return cache.cacheFirst();
    }

    @GetMapping("/cache/fallback")
    public DemoResult cachedFallback() {
        return cache.cachedFallback();
    }

    @GetMapping("/cache/revalidate/{id}")
    public DemoResult revalidate(@PathVariable long id) {
        return cache.revalidation(id);
    }

    @GetMapping("/cache/deduplicate")
    public DemoResult deduplicate() {
        return cache.deduplication();
    }

    @GetMapping("/orchestration/scope")
    public DemoResult scope() {
        return orchestration.scope();
    }

    @GetMapping("/orchestration/sequence")
    public DemoResult sequence() {
        return orchestration.sequence();
    }

    @GetMapping("/orchestration/parallel")
    public DemoResult parallel(@RequestParam(defaultValue = "3000") long slowMs) {
        return orchestration.parallel(slowMs);
    }

    @GetMapping("/orchestration/ordered")
    public DemoResult ordered() {
        return orchestration.orderedByKey();
    }

    @GetMapping("/remote/operation")
    public DemoResult operation(@RequestParam(defaultValue = "3") int pollsUntilDone) {
        return remote.operation(pollsUntilDone);
    }

    @GetMapping("/remote/reconciliation")
    public DemoResult reconciliation() {
        return remote.reconciliation();
    }

    @GetMapping("/streaming/sse")
    public DemoResult sse(@RequestParam(defaultValue = "5") int count, @RequestParam(defaultValue = "100") long delayMs,
                          @RequestParam(defaultValue = "2000") long idleMs) {
        return streaming.sse(count, delayMs, idleMs);
    }

    @GetMapping("/streaming/ndjson")
    public DemoResult ndjson(@RequestParam(defaultValue = "5") int count) {
        return streaming.ndjson(count);
    }

    @GetMapping("/routing/load-balancer")
    public DemoResult loadBalancer() {
        return routing.loadBalancing();
    }

    @GetMapping("/routing/hedging")
    public DemoResult hedging() {
        return routing.hedging();
    }

    @GetMapping("/routing/shadow")
    public DemoResult shadow() {
        return routing.shadow();
    }

    @GetMapping("/routing/priority")
    public DemoResult priority() {
        return routing.priority();
    }
}
