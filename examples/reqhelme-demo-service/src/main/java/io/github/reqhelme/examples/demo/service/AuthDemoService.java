package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.examples.demo.client.LegacyApiClient;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** OAuth2 client credentials from YAML, a custom login from Java, token caching under concurrency. */
@Service
public class AuthDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String PROFILE = "/protected/profile";

    private final ReqHelmeClient secured;
    private final LegacyApiClient legacy;

    public AuthDemoService(@Qualifier("secured") ReqHelmeClient secured, LegacyApiClient legacy) {
        this.secured = secured;
        this.legacy = legacy;
    }

    public DemoResult oauth2() {
        long start = System.nanoTime();
        return DemoResult.of("AUTH-001", start, secured.get().uri(PROFILE).retrieve().body(JSON_OBJECT),
                "token fetched once, cached, sent only to localhost");
    }

    /** 20 concurrent calls share one token request (single flight). */
    public DemoResult concurrentTokenUse() {
        long start = System.nanoTime();
        List<CompletableFuture<Map<String, Object>>> calls = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            calls.add(secured.get().uri(PROFILE).retrieve().bodyAsync(JSON_OBJECT));
        }
        calls.forEach(CompletableFuture::join);
        return DemoResult.of("AUTH-002", start, Map.of("calls", calls.size()),
                "check /scenario/counters on 8081: auth.token increased by at most 1");
    }

    public DemoResult customLogin() {
        long start = System.nanoTime();
        return DemoResult.of("AUTH-003", start, legacy.profile(), "custom JSON login, token path data.session.token");
    }
}
