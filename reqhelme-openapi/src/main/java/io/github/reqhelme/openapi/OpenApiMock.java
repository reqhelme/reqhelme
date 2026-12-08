package io.github.reqhelme.openapi;

import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.test.MockHttp;
import io.github.reqhelme.test.MockResponse;
import io.github.reqhelme.test.RecordedRequest;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registers stubs on a {@link MockHttp} for every operation of an OpenAPI 3 or Swagger 2 document,
 * so code can be developed and tested against a service that is not available yet.
 *
 * <pre>{@code
 * MockHttp mock = MockHttp.create();
 * OpenApiMock contract = OpenApiMock.register(mock, Path.of("src/test/resources/payments-api.yaml"));
 * ReqHelmeClient client = ReqHelmeClient.builder().baseUrl("http://payments.test").transport(mock).build();
 * ...
 * assertThat(contract.violations()).isEmpty();
 * }</pre>
 *
 * <ul>
 *   <li>Responses use the operation's first 2xx response: its example, the first named example, or a
 *       deterministic value generated from the schema.</li>
 *   <li>Requests are checked for required query parameters, headers and bodies. A violation is
 *       answered with 400 and recorded in {@link #violations()}.</li>
 *   <li>Only local {@code $ref}s ({@code #/...}) are resolved; remote or file references are
 *       rejected, so loading a document never touches the network or the file system.</li>
 * </ul>
 * A mock that answers is no proof that the real service, its authentication or permissions work.
 */
public final class OpenApiMock {

    private static final String OPENAPI = "openapi";
    private static final String SWAGGER = "swagger";
    private static final String PATHS = "paths";
    private static final String SERVERS = "servers";
    private static final String URL = "url";
    private static final String BASE_PATH = "basePath";
    private static final String PARAMETERS = "parameters";
    private static final String RESPONSES = "responses";
    private static final String REQUEST_BODY = "requestBody";
    private static final String REQUIRED = "required";
    private static final String IN = "in";
    private static final String NAME = "name";
    private static final String QUERY = "query";
    private static final String HEADER = "header";
    private static final String BODY = "body";
    private static final String DEFAULT_RESPONSE = "default";
    private static final String SUCCESS_RANGE = "2XX";
    private static final String SUCCESS_PREFIX = "2";
    private static final int STATUS_CODE_LENGTH = 3;
    private static final int SUCCESS_STATUS = 200;
    private static final String VIOLATION_ERROR = "error";
    private static final String VIOLATION_DETAILS = "details";
    private static final String VIOLATION_TITLE = "contract violation";
    private static final int VIOLATION_STATUS = 400;
    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "options", "head", "patch");

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final List<String> violations = new CopyOnWriteArrayList<>();
    private final List<String> operations = new ArrayList<>();

    private OpenApiMock() {
    }

    public static OpenApiMock register(MockHttp mock, Path document) throws IOException {
        try (InputStream in = Files.newInputStream(document)) {
            return register(mock, in);
        }
    }

    /** Reads JSON or YAML. */
    public static OpenApiMock register(MockHttp mock, InputStream document) throws IOException {
        Objects.requireNonNull(mock, "mock");
        String text = new String(document.readAllBytes(), StandardCharsets.UTF_8);
        Object parsed = YAML.readValue(text, Object.class);
        if (!(parsed instanceof Map<?, ?> root)) {
            throw new IllegalArgumentException("Not an OpenAPI document");
        }
        OpenApiMock contract = new OpenApiMock();
        contract.registerAll(mock, root);
        return contract;
    }

    /** Contract violations seen so far ({@code "POST /payments: missing required header Idempotency-Key"}). */
    public List<String> violations() {
        return List.copyOf(violations);
    }

    /** Registered operations, e.g. {@code GET /customers/{id}}. */
    public List<String> operations() {
        return List.copyOf(operations);
    }

    private void registerAll(MockHttp mock, Map<?, ?> root) {
        boolean swagger2 = root.containsKey(SWAGGER);
        if (!swagger2 && !root.containsKey(OPENAPI)) {
            throw new IllegalArgumentException("Document has neither 'openapi' nor 'swagger' version field");
        }
        Refs refs = new Refs(root);
        String basePath = basePath(root, swagger2);
        Map<?, ?> paths = map(root.get(PATHS));
        for (Map.Entry<?, ?> pathEntry : paths.entrySet()) {
            String template = basePath + pathEntry.getKey();
            Map<?, ?> pathItem = refs.resolveMap(pathEntry.getValue());
            List<Object> sharedParameters = list(pathItem.get(PARAMETERS));
            for (String method : METHODS) {
                if (!(pathItem.get(method) instanceof Map<?, ?> operation)) {
                    continue;
                }
                List<Object> parameters = new ArrayList<>(sharedParameters);
                parameters.addAll(list(operation.get(PARAMETERS)));
                HttpMethod httpMethod = HttpMethod.valueOf(method.toUpperCase(Locale.ROOT));
                Response response = Response.of(refs.resolveMap(operation.get(RESPONSES)), refs, swagger2);
                Requirements requirements = Requirements.of(parameters, operation, refs, swagger2);
                String name = httpMethod + " " + template;
                operations.add(name);
                mock.on(httpMethod, template).respond(request -> answer(name, request, requirements, response));
            }
        }
    }

    private MockResponse answer(String operation, RecordedRequest request, Requirements requirements,
                                Response response) {
        List<String> problems = requirements.check(request);
        if (!problems.isEmpty()) {
            problems.forEach(problem -> violations.add(operation + ": " + problem));
            return MockResponse.json(VIOLATION_STATUS, JSON.writeValueAsString(Map.of(VIOLATION_ERROR,
                    VIOLATION_TITLE, VIOLATION_DETAILS, problems)));
        }
        if (response.body == null) {
            return MockResponse.status(response.status);
        }
        return MockResponse.json(response.status, JSON.writeValueAsString(response.body));
    }

    private static String basePath(Map<?, ?> root, boolean swagger2) {
        String path = "";
        if (swagger2) {
            path = root.get(BASE_PATH) instanceof String s ? s : "";
        } else if (list(root.get(SERVERS)).stream().findFirst().orElse(null) instanceof Map<?, ?> server
                && server.get(URL) instanceof String url) {
            try {
                String raw = URI.create(url).getRawPath();
                path = raw == null ? "" : raw;
            } catch (IllegalArgumentException ignored) {
                path = "";
            }
        }
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    static List<Object> list(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        return new ArrayList<>();
    }

    /** Status and body of an operation's success response. */
    private record Response(int status, Object body) {

        static Response of(Map<?, ?> responses, Refs refs, boolean swagger2) {
            Object exact = null;
            Object range = null;
            Object fallback = null;
            for (Object key : responses.keySet()) {
                String code = String.valueOf(key);
                if (code.length() == STATUS_CODE_LENGTH && code.startsWith(SUCCESS_PREFIX) && isDigits(code)
                        && (exact == null || code.compareTo(String.valueOf(exact)) < 0)) {
                    exact = key;
                } else if (SUCCESS_RANGE.equalsIgnoreCase(code)) {
                    range = key;
                } else if (DEFAULT_RESPONSE.equals(code)) {
                    fallback = key;
                }
            }
            Object chosen = exact != null ? exact : range != null ? range : fallback;
            if (chosen == null) {
                return new Response(SUCCESS_STATUS, null);
            }
            int status = chosen == exact ? Integer.parseInt(String.valueOf(exact)) : SUCCESS_STATUS;
            Map<?, ?> response = refs.resolveMap(responses.get(chosen));
            return new Response(status, Examples.forResponse(response, refs, swagger2));
        }

        private static boolean isDigits(String code) {
            for (int i = 0; i < code.length(); i++) {
                if (!Character.isDigit(code.charAt(i))) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Required parameters, headers and body of one operation. */
    private record Requirements(List<String> query, List<String> headers, boolean body) {

        static Requirements of(List<Object> parameters, Map<?, ?> operation, Refs refs, boolean swagger2) {
            List<String> query = new ArrayList<>();
            List<String> headers = new ArrayList<>();
            boolean body = false;
            for (Object raw : parameters) {
                Map<?, ?> parameter = refs.resolveMap(raw);
                if (!Boolean.TRUE.equals(parameter.get(REQUIRED))) {
                    continue;
                }
                String location = String.valueOf(parameter.get(IN));
                String name = String.valueOf(parameter.get(NAME));
                switch (location) {
                    case QUERY -> query.add(name);
                    case HEADER -> headers.add(name);
                    case BODY -> body = true;
                    default -> {
                        // path parameters are guaranteed by the matched template
                    }
                }
            }
            if (!swagger2 && Boolean.TRUE.equals(refs.resolveMap(operation.get(REQUEST_BODY)).get(REQUIRED))) {
                body = true;
            }
            return new Requirements(List.copyOf(query), List.copyOf(headers), body);
        }

        List<String> check(RecordedRequest request) {
            List<String> problems = new ArrayList<>();
            String rawQuery = request.uri().getRawQuery() == null ? "" : request.uri().getRawQuery();
            for (String name : query) {
                if (!(("&" + rawQuery).contains("&" + name + "="))) {
                    problems.add("missing required query parameter " + name);
                }
            }
            for (String name : headers) {
                if (request.header(name) == null) {
                    problems.add("missing required header " + name);
                }
            }
            if (body && request.body().length == 0) {
                problems.add("missing required request body");
            }
            return problems;
        }
    }
}
