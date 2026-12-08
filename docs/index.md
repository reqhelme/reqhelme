# ReqHelme

**Master every request. Simple by default. Powerful when needed.**

ReqHelme is an HTTP client library for Java and Spring Boot. If you know Spring's `RestClient`, you
already know its API. What it adds is the part production integrations usually build by hand: every
request ends within a hard deadline, retries never duplicate a payment, tokens renew themselves, a
slow dependency can be answered from its last good response, and every call can be explained
afterwards.

```java
Customer customer = client.get()
        .uri("/customers/{id}", id)
        .timeout(Duration.ofSeconds(3))   // the whole request, not just the connect phase
        .retrieve()
        .body(Customer.class);
```

## Install

| ReqHelme | Java | Spring Boot |
|---|---|---|
| 1.1.x | 21+ | 4.2.x |
| 1.0.x | 21+ | 4.1.x |

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.reqhelme</groupId>
            <artifactId>reqhelme-bom</artifactId>
            <version>1.1.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.reqhelme</groupId>
        <artifactId>reqhelme-spring-boot-starter</artifactId>
    </dependency>
</dependencies>
```

Gradle: `implementation(platform("io.github.reqhelme:reqhelme-bom:1.1.1"))` and
`implementation("io.github.reqhelme:reqhelme-spring-boot-starter")`. Without Spring, use
`reqhelme-client` and `reqhelme-jackson`.

## Why ReqHelme

| Problem | What ReqHelme does |
|---|---|
| A request hangs long after its timeout | One **total deadline** per request covering queueing, authentication, sending, waiting, reading and conversion |
| A retry pays an invoice twice | Retries only replay requests that are safe to replay, for example with an idempotency key |
| Access tokens expire mid-traffic | Tokens are cached, renewed before expiry, fetched once for concurrent callers, and shared between instances if you want |
| A slow dependency drags your service down | Concurrency limits, circuit breaker, rate limiter, fallbacks, hedging, last-good-response fallback |
| Nobody can tell why a call was slow | Per-phase timings in one log line, Micrometer metrics and tracing, and an optional diagnostics page |

## Where to go next

- [Getting started](GETTING_STARTED.md): installation, essential features and practical scenarios in a few minutes, including migrating from `RestClient`.
- [Complete reference](COMPLETE_REFERENCE.md): every option, default, configuration property and extension point.
- [Source code and issues](https://github.com/reqhelme/reqhelme) on GitHub.
- [Changelog](https://github.com/reqhelme/reqhelme/blob/master/CHANGELOG.md).
