# RestClient functional parity

Baseline: **Spring Framework 7.1.0** `RestClient` (javadoc audited 2026-12-07,
https://docs.spring.io/spring-framework/docs/7.1.x/javadoc-api/org/springframework/web/client/RestClient.html,
all nested types). Deprecated-for-removal members are listed but are not parity targets.

Status: **W** = written (not compiled/tested yet), **P** = planned (phase), **D** = documented difference.
Test IDs refer to test classes in `reqhelme-client/src/test`.

## RestClient (static and instance)

| RestClient | ReqHelme | Status | Notes / tests |
|---|---|---|---|
| `create()` | `ReqHelmeClient.create()` | W | `ReqHelmeClientTest.getStringWithAbsoluteUriAndNoConfiguration` |
| `create(String)` / `create(URI)` | `create(String)` / `create(URI)` | W | |
| `create(RestTemplate)` / `builder(RestTemplate)` | Spring module migration helper | P (5) | Copies converters/interceptors/factory config; does not use RestTemplate at runtime (ADR-0003) |
| `builder()` | `builder()` | W | Immutable builder (ADR-0005) |
| `get/head/delete/options()` | same | W | |
| `post/put/patch()` | same | W | |
| `method(HttpMethod)` | `method(HttpMethod)` | W | Extension methods via `HttpMethod.valueOf` |
| `mutate()` | `mutate()` | W | Shares transport; `ThreadSafetyTest`, `ReqHelmeClientTest.requestStatusHandlerWinsOverDefault` |

## Builder

| RestClient.Builder | ReqHelme | Status | Notes |
|---|---|---|---|
| `baseUrl(String/URI)` | same | W | `UriBuilderFactoryTest` |
| `defaultUriVariables(Map)` | same | W | D: with positional args, names present in defaults use the default (Spring ignores defaults when varargs are given) |
| `uriBuilderFactory(UriBuilderFactory)` | same (ReqHelme interface) | W | Spring factory adapter: P (5) |
| `defaultHeader/defaultHeaders` | same | W | |
| `defaultCookie/defaultCookies` | same | W | |
| `defaultApiVersion(Object)` | same | W | |
| `apiVersionInserter(ApiVersionInserter)` | same (header, query, path segment, media type parameter) | W | |
| `defaultRequest(Consumer)` | same | W | Applied when each spec is created |
| `defaultStatusHandler(Predicate, ErrorHandler)` | `defaultStatusHandler(Predicate<HttpStatus>, ResponseErrorHandler)` | W | |
| `defaultStatusHandler(ResponseErrorHandler)` (deprecated 7.1) | Spring adapter | P (5) | Not a parity target |
| `requestInterceptor(s)` | same (`ClientInterceptor`) | W | Spring interceptor adapter P (5) |
| `requestInitializer(s)` | same (`ClientRequestInitializer`) | W | |
| `requestFactory(ClientHttpRequestFactory)` | `transport(HttpTransport)` | W / P (5) | Spring factory adapter with capability matrix P (5) |
| `bufferContent(BiPredicate)` | same | W | Bounded to 16 MiB |
| `configureMessageConverters(Consumer<ClientBuilder>)` | `converters(Consumer<List<BodyConverter>>)` + directional converters | W | Spring converter bridge P (5) |
| `messageConverters(...)` (deprecated 7.0) | — | D | Not a parity target |
| `observationRegistry/observationConvention` | `lifecycleListener` now; Micrometer bridge | P (5) | |
| `apply(Consumer<Builder>)` | `apply(Function<Builder,Builder>)` | D | Immutable builder (ADR-0005) |
| `clone()` | not needed | D | Immutable builder; reuse/fork it directly |
| `build()` | same | W | |

## UriSpec

| RestClient | ReqHelme | Status |
|---|---|---|
| `uri(URI)` | same; relative URIs resolved against base URL | W |
| `uri(String, Object...)` | same | W |
| `uri(String, Map)` | same | W |
| `uri(String, Function<UriBuilder,URI>)` | same (ReqHelme `UriBuilder`) | W |
| `uri(Function<UriBuilder,URI>)` | same | W |

## RequestHeadersSpec

| RestClient | ReqHelme | Status | Notes |
|---|---|---|---|
| `accept(MediaType...)` | same | W | |
| `acceptCharset(Charset...)` | same | W | |
| `apiVersion(Object)` | same | W | `ReqHelmeClientTest.apiVersionInsertion` |
| `attribute/attributes` | same | W | |
| `cookie/cookies` | same | W | |
| `header/headers` | same, plus `removeHeader` | W | Request values replace defaults with the same name (as in Spring) |
| `httpRequest(Consumer<ClientHttpRequest>)` | native request customization | P (2b) | Needs per-transport typed hook; must not bypass security policy |
| `ifModifiedSince/ifNoneMatch` | same | W | |
| `retrieve()` | same | W | |
| `exchange(fn)` / `exchange(fn, close)` | same | W | `ReqHelmeClientTest.exchange*` |
| `exchangeForRequiredValue(fn[, close])` | same | W | |

## RequestBodySpec

| RestClient | ReqHelme | Status | Notes |
|---|---|---|---|
| `contentLength(long)` | same | W | Validated against serialized length |
| `contentType(MediaType)` | same | W | |
| `body(Object)` | same; `Path` streamed, `InputStream` non-repeatable | W | |
| `body(T, ParameterizedTypeReference)` | `body(T, TypeRef<T>)` | W | Spring PTR adapter P (5) |
| `body(StreamingHttpOutputMessage.Body)` | `body(StreamingBody)` | W | `ReqHelmeClientTest.streamingBodyIsSentWithoutBuffering` |
| `hint(String, Object)` | same | W | |
| multipart bodies | `MultipartData` (typed parts, per-part headers, streamed files) | W | `WorkloadAndContextTest.multipart*` |

## ResponseSpec

| RestClient | ReqHelme | Status | Notes |
|---|---|---|---|
| `body(Class/PTR)` | `body(Class/TypeRef)` | W | |
| `requiredBody(Class/PTR)` (7.0.4) | same | W | Throws `ConversionException` when empty |
| `toEntity(Class/PTR)` | same | W | |
| `toBodilessEntity()` | same | W | |
| `onStatus(Predicate, ErrorHandler)` | same | W | First match wins; request before default |
| `onStatus(ResponseErrorHandler)` (deprecated 7.1) | Spring adapter | P (5) | |
| `hint(String, Object)` | same | W | |
| — | `acceptStatus(int...)`, `*Async` variants | W | ReqHelme additions |

## Exchange types

| RestClient | ReqHelme | Status |
|---|---|---|
| `ExchangeFunction` | `ReqHelmeClient.ExchangeFunction` | W |
| `RequiredValueExchangeFunction` | same | W |
| `ConvertibleClientHttpResponse.bodyTo(Class/PTR)` | `ConvertibleResponse.bodyTo(Class/TypeRef)` | W |
| `ConvertibleClientHttpResponse.createException()` (7.0) | `createException()` | W |
| `ErrorHandler.handle(HttpRequest, ClientHttpResponse)` | `ResponseErrorHandler.handle(ClientRequest, ClientResponse)` | W |

## Behavioral differences (documented)

- Default `String` charset is UTF-8, not ISO-8859-1, for `text/*` without a charset.
- Every call has a total deadline (default 30s). RestClient has none.
- `exchange` bypasses status handlers, as in RestClient, but never the deadline, cancellation,
  security checks or cleanup.
- Only `http`/`https` URIs are accepted.
- Redirects are not followed by the default transport (security default). A redirect policy is
  planned.

Parity is a release gate: every **P** row must become **W** and then tested before 1.0.
