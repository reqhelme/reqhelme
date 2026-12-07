# ADR-0012: Authentication and token lifecycle

Status: accepted (Phase 7, first part)

## Decision

- `AuthProvider` is applied once per physical attempt, after interceptors and before sending, so
  retries and replays carry current credentials. Built-ins: bearer (static or supplier), basic,
  API key header, and `Auth.tokens(TokenSource)`.
- **Credential scoping.** `builder.auth(provider)` binds credentials to the base URL's origin.
  `auth(provider, hosts...)` lists other hosts explicitly. A client with auth but neither is
  rejected at build time, so a token can never follow a dynamic URL to a third party. Redirects to
  other origins strip `Authorization` (ADR-0008). Request-level `.auth(...)` is explicit and applies
  to that request's destination; `.noAuth()` sends without credentials.
- **Token cache.** One acquisition at a time per cache. Each waiter waits only for its own deadline,
  and waiters timing out never cancel the shared acquisition, which has its own limit
  (`fetchTimeout`). Tokens refresh in the background `refreshBefore` (≤ half the lifetime, with
  jitter) ahead of expiry while the current token stays in use. Version numbers ensure a late
  acquisition never overwrites a newer token. After a failed acquisition, requests fail fast for
  `failureBackoff` so callers don't stampede a failing identity provider.
- **401 handling.** Only the rejected token version is invalidated, and the request is replayed once
  (repeatable bodies only, within the deadline). The replay does not consume a retry attempt. 403
  never triggers a refresh.
- **Lifetimes.** Lifetimes come from `expires_in`, an absolute expiry field or a configured fixed
  lifetime. Without one, the token is used until the server rejects it. JWT claims are not parsed.
- **Token endpoints.** `OAuth2ClientCredentials` (Basic header or body authentication, scopes,
  audience) and `JsonTokenEndpoint` for non-standard login APIs (form or JSON body, nested JSON
  paths, relative or absolute expiry, optional refresh endpoint). Secrets can be suppliers, so
  rotation needs no restart. Token endpoints use a separate client without auth (no recursion), and
  responses are parsed with a small built-in JSON reader, so no JSON library is required.
- **Secrets** never appear in `toString()`, exception messages or logs. Token endpoint errors report
  only the HTTP status.
- **Spring Boot:** `reqhelme.clients.<name>.auth` with `provider` (bean), `bearer-token`,
  `basic.*`, `oauth2.*` and `hosts`. Auth in `reqhelme.defaults` is rejected.

## Not yet

Spring Security `OAuth2AuthorizedClientManager` adapter, HMAC request signing, mTLS certificate
rotation, distributed token storage, auth events in summaries and the dashboard.

## Addendum: HMAC request signing

`HmacRequestSigner` is a request interceptor and is registered last. For allowlisted hosts only, it
adds:
- an RFC 9530 `Content-Digest` (SHA-256) over the exact body bytes (streaming bodies are refused unless
  explicitly allowed as `UNSIGNED-PAYLOAD`);
- a timestamp header;
- `X-Signature: keyId,algorithm,signature`: HMAC-SHA256 over method, path with query, host, timestamp
  and digest. The canonical string can be replaced for servers with their own scheme.

The secret is read from a supplier per request and only a copy of it is wiped. Retries reuse the
signed request, and a signature never reaches a host outside the allowlist.
