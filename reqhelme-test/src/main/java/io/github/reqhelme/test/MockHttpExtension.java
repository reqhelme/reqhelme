package io.github.reqhelme.test;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.commons.support.AnnotationSupport;

import java.util.List;

/**
 * JUnit Jupiter extension behind {@link ReqHelmeMockTest}; can also be registered directly with
 * {@code @ExtendWith(MockHttpExtension.class)}. Mocks and servers are created per test method and
 * cleaned up after it.
 */
public final class MockHttpExtension implements ParameterResolver, AfterEachCallback {

    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(MockHttpExtension.class);
    private static final String MOCK_KEY = "mock";
    private static final String SERVER_KEY = "server";

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        Class<?> type = parameter.getParameter().getType();
        return type == MockHttp.class || type == MockServer.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        ExtensionContext.Store store = context.getStore(NAMESPACE);
        MockHttp mock = store.computeIfAbsent(MOCK_KEY, key -> MockHttp.create(), MockHttp.class);
        if (parameter.getParameter().getType() == MockHttp.class) {
            return mock;
        }
        return store.computeIfAbsent(SERVER_KEY, key -> mock.startServer(), MockServer.class);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        ExtensionContext.Store store = context.getStore(NAMESPACE);
        MockServer server = store.remove(SERVER_KEY, MockServer.class);
        if (server != null) {
            server.close();
        }
        MockHttp mock = store.remove(MOCK_KEY, MockHttp.class);
        if (mock == null || !failOnUnmatched(context)) {
            return;
        }
        List<RecordedRequest> unmatched = mock.unmatchedRequests();
        if (!unmatched.isEmpty()) {
            RecordedRequest first = unmatched.getFirst();
            throw new AssertionError(unmatched.size() + " request(s) matched no stub, first: " + first.method() + " "
                    + first.uri().getRawPath());
        }
    }

    private static boolean failOnUnmatched(ExtensionContext context) {
        return AnnotationSupport.findAnnotation(context.getRequiredTestClass(), ReqHelmeMockTest.class)
                .map(ReqHelmeMockTest::failOnUnmatched)
                .orElse(true);
    }
}
