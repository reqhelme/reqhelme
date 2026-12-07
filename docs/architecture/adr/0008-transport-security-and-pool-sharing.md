# ADR-0008: Transport security, redirects and connection pool sharing

Status: accepted (implements CONFIGURATION_PROMPT_2, part 2)

## Decision

- `TransportOptions` (connect timeout, read inactivity, HTTP/2, `TlsSettings`, `ProxySettings`,
  max response body size) fully identifies a physical connection pool.
- `TransportRegistry` shares one reference-counted JDK transport per distinct `TransportOptions`.
  Clients with equal options share a pool. Any difference in TLS identity, verification, proxy or
  protocol gets its own pool, so an insecure connection can never be reused for a verifying
  client and client certificates never cross. Request-level settings never create pools.
  Isolated resource groups use a unique key and always get a dedicated pool.
- TLS is secure by default. Certificate and hostname verification are **independent** switches,
  implemented with a policy `X509ExtendedTrustManager`:
  - certificate validation without hostname matching uses JSSE's two-argument check;
  - hostname matching without certificate validation uses RFC 6125 subjectAltName matching.
  Insecure settings log one warning when the pool is created.
- A custom `SSLContext` is used as-is. Combining it with trust/key stores, verification switches or
  pins is rejected at build time. Spring Boot SSL bundles resolve to an `SSLContext`.
- Proxy credentials are only answered for proxy challenges (`RequestorType.PROXY`).
- Redirects are followed by ReqHelme, not by the transport, so each hop is inside the deadline and
  gets the security checks in `RedirectPolicy`. The default is not to follow redirects.
- Response size limits are enforced while streaming, before anything is buffered.

## Request-level TLS

Not supported. A request that needs different TLS uses a resource group with its own TLS settings,
which selects a compatible pool instead of mutating a shared one.

## Capability matrix (JDK transport)

| Capability | Status |
|---|---|
| Custom SSLContext, trust store, key store (mTLS) | supported |
| Independent certificate / hostname verification | supported (policy trust manager) |
| Protocols, cipher suites | supported |
| Public key pinning | supported |
| HTTP proxy, CONNECT tunneling, proxy auth (Basic) | supported |
| SOCKS proxy | not supported by `java.net.http`; a selector returning SOCKS fails at connect |
| Per-request connect timeout | no (per pool); request deadline still caps it |
| Write timeout | no; total deadline applies |
| DNS/connect/TLS phase timings | not measurable; reported as unavailable |
| Custom DNS resolver, local address binding, socket options | not supported |
| Active cancellation | supported (`CompletableFuture.cancel`, subscription cancel) |
| HTTP/2 | supported |
| Response decompression | not automatic (planned as an opt-in feature) |
| Redirects | handled by ReqHelme, not the transport |

Unsupported options are not exposed as settings, so they can't be silently ignored.

## Addendum: certificate rotation

`CertificateReloader` supplies one `SSLContext` whose key and trust managers delegate to the
currently loaded stores.
- Files are checked during handshakes at most once per interval (default 1 minute), with no
  background thread, or on `reload()`. A file is reloaded when its modification time or size
  changes.
- An unreadable or half-written file keeps the previous material and is reported by `lastError()`.
- New handshakes pick up new material; pooled connections keep theirs until closed.
- Passwords come from suppliers and are wiped after loading.
