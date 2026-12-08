package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.HostPattern;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Immutable set of scoped exception mappers.
 *
 * <p>Resolution order: request, endpoint, client, host, global. The first scope with a matching
 * mapper wins; inside a scope the mapper for the closest superclass of the failure wins. Mappers
 * registered for a supertype never receive {@link ReqHelmeCancelledException}; register for that
 * type explicitly to map cancellations. Registering two mappers for the same type, scope and
 * selector is rejected at build time.
 */
public final class ExceptionHandlers {

    /** Handler scopes in resolution order. */
    public enum Scope {
        REQUEST, ENDPOINT, CLIENT, HOST, GLOBAL
    }

    /** A registered mapper. {@code selector} is the endpoint, client name or host pattern, or {@code null}. */
    public record Registration(Scope scope, String selector, Class<? extends Throwable> type,
                               ExceptionMapper<Throwable> mapper) {
    }

    private static final ExceptionHandlers EMPTY = new ExceptionHandlers(List.of());

    private final List<Registration> registrations;
    private final List<HostPattern> hostPatterns;

    private ExceptionHandlers(List<Registration> registrations) {
        this.registrations = List.copyOf(registrations);
        List<HostPattern> patterns = new ArrayList<>(this.registrations.size());
        for (Registration registration : this.registrations) {
            patterns.add(registration.scope() == Scope.HOST ? HostPattern.parse(registration.selector()) : null);
        }
        this.hostPatterns = patterns;
        validate(this.registrations, patterns);
    }

    public static ExceptionHandlers empty() {
        return EMPTY;
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean isEmpty() {
        return registrations.isEmpty();
    }

    public List<Registration> registrations() {
        return registrations;
    }

    /** Combines two sets; conflicting registrations are rejected. */
    public ExceptionHandlers merge(ExceptionHandlers other) {
        if (other.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return other;
        }
        List<Registration> combined = new ArrayList<>(registrations);
        combined.addAll(other.registrations);
        return new ExceptionHandlers(combined);
    }

    /**
     * Combines two sets where {@code overrides} wins: its registrations replace this set's
     * registrations for the same scope, selector and exception type. Used to let an application
     * replace handlers contributed by a shared library.
     */
    public ExceptionHandlers overriddenBy(ExceptionHandlers overrides) {
        if (overrides.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return overrides;
        }
        List<Registration> combined = new ArrayList<>(registrations.size() + overrides.registrations.size());
        for (Registration registration : registrations) {
            if (overrides.registrations.stream().noneMatch(o -> sameKey(o, registration))) {
                combined.add(registration);
            }
        }
        combined.addAll(overrides.registrations);
        return new ExceptionHandlers(combined);
    }

    private static boolean sameKey(Registration a, Registration b) {
        return a.scope() == b.scope() && a.type() == b.type() && Objects.equals(selectorKey(a), selectorKey(b));
    }

    private static String selectorKey(Registration registration) {
        return registration.scope() == Scope.HOST ? HostPattern.parse(registration.selector()).key()
                : registration.selector();
    }

    /** The best registration for the failure, or {@code null}. */
    public Registration resolve(Throwable failure, RequestContext context) {
        for (Scope scope : Scope.values()) {
            Registration best = null;
            int bestDistance = Integer.MAX_VALUE;
            boolean bestExactHost = false;
            for (int i = 0; i < registrations.size(); i++) {
                Registration registration = registrations.get(i);
                if (registration.scope() != scope || !selectorMatches(registration, hostPatterns.get(i), context)) {
                    continue;
                }
                int distance = distance(failure.getClass(), registration.type());
                if (distance < 0) {
                    continue;
                }
                boolean exactHost = scope == Scope.HOST && hostPatterns.get(i).isExact();
                if (distance < bestDistance || (distance == bestDistance && exactHost && !bestExactHost)) {
                    best = registration;
                    bestDistance = distance;
                    bestExactHost = exactHost;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private static boolean selectorMatches(Registration registration, HostPattern hostPattern, RequestContext context) {
        return switch (registration.scope()) {
            case REQUEST, GLOBAL -> true;
            case CLIENT -> registration.selector() == null || registration.selector().equals(context.clientName());
            case ENDPOINT -> context.method() != null && context.uriTemplate() != null
                    && registration.selector().equals(endpointKey(context.method(), context.uriTemplate()));
            case HOST -> hostPattern.matches(context.uri());
        };
    }

    /** Superclass steps from {@code failureType} to {@code handlerType}; -1 if not applicable. */
    private static int distance(Class<?> failureType, Class<?> handlerType) {
        if (ReqHelmeCancelledException.class.isAssignableFrom(failureType)
                && !ReqHelmeCancelledException.class.isAssignableFrom(handlerType)) {
            return -1;
        }
        int steps = 0;
        for (Class<?> current = failureType; current != null; current = current.getSuperclass()) {
            if (current == handlerType) {
                return steps;
            }
            steps++;
        }
        return handlerType.isAssignableFrom(failureType) ? 1000 : -1;
    }

    static String endpointKey(HttpMethod method, String uriTemplate) {
        return method.name() + ' ' + uriTemplate;
    }

    private static void validate(List<Registration> registrations, List<HostPattern> hostPatterns) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < registrations.size(); i++) {
            Registration registration = registrations.get(i);
            String selector = registration.scope() == Scope.HOST ? hostPatterns.get(i).key() : registration.selector();
            String key = registration.scope() + "|" + selector + "|" + registration.type().getName();
            if (!seen.add(key)) {
                throw new ReqHelmeConfigurationException("Ambiguous exception handlers: more than one "
                        + registration.scope() + " handler for " + registration.type().getName()
                        + (selector == null ? "" : " (" + selector + ")"));
            }
        }
    }

    /** Mutable builder. */
    public static final class Builder {
        private final List<Registration> registrations = new ArrayList<>();

        private Builder() {
        }

        public <E extends Throwable> Builder global(Class<E> type, ExceptionMapper<? super E> mapper) {
            return add(Scope.GLOBAL, null, type, mapper);
        }

        public <E extends Throwable> Builder global(Class<E> type, Function<? super E, ? extends RuntimeException> mapper) {
            return add(Scope.GLOBAL, null, type, adapt(mapper));
        }

        /** Host ({@code api.example.com}), subdomain wildcard ({@code *.example.com}) or origin ({@code https://api.example.com:8443}). */
        public <E extends Throwable> Builder host(String hostPattern, Class<E> type, ExceptionMapper<? super E> mapper) {
            HostPattern.parse(hostPattern);
            return add(Scope.HOST, hostPattern, type, mapper);
        }

        public <E extends Throwable> Builder host(String hostPattern, Class<E> type,
                                                  Function<? super E, ? extends RuntimeException> mapper) {
            return host(hostPattern, type, adapt(mapper));
        }

        public <E extends Throwable> Builder client(String clientName, Class<E> type, ExceptionMapper<? super E> mapper) {
            return add(Scope.CLIENT, Objects.requireNonNull(clientName, "clientName"), type, mapper);
        }

        public <E extends Throwable> Builder client(String clientName, Class<E> type,
                                                    Function<? super E, ? extends RuntimeException> mapper) {
            return client(clientName, type, adapt(mapper));
        }

        /** Matches requests built with exactly this method and URI template. */
        public <E extends Throwable> Builder endpoint(HttpMethod method, String uriTemplate, Class<E> type,
                                                      ExceptionMapper<? super E> mapper) {
            return add(Scope.ENDPOINT, endpointKey(method, uriTemplate), type, mapper);
        }

        public <E extends Throwable> Builder endpoint(HttpMethod method, String uriTemplate, Class<E> type,
                                                      Function<? super E, ? extends RuntimeException> mapper) {
            return endpoint(method, uriTemplate, type, adapt(mapper));
        }

        /** Registers all {@link ReqHelmeExceptionHandler} methods of a {@link ReqHelmeAdvice} object. */
        public Builder advice(Object advice) {
            Class<?> adviceClass = advice.getClass();
            ReqHelmeAdvice annotation = adviceClass.getAnnotation(ReqHelmeAdvice.class);
            if (annotation == null) {
                throw new ReqHelmeConfigurationException(adviceClass.getName() + " is not annotated with @ReqHelmeAdvice");
            }
            if (annotation.hosts().length > 0 && annotation.clients().length > 0) {
                throw new ReqHelmeConfigurationException("@ReqHelmeAdvice cannot combine hosts and clients: "
                        + adviceClass.getName());
            }
            for (Method method : adviceClass.getMethods()) {
                ReqHelmeExceptionHandler handler = method.getAnnotation(ReqHelmeExceptionHandler.class);
                if (handler == null) {
                    continue;
                }
                ExceptionMapper<Throwable> mapper = methodMapper(advice, method);
                for (Class<? extends Throwable> type : handledTypes(method, handler)) {
                    if (annotation.hosts().length > 0) {
                        for (String host : annotation.hosts()) {
                            host(host, type, mapper);
                        }
                    } else if (annotation.clients().length > 0) {
                        for (String client : annotation.clients()) {
                            client(client, type, mapper);
                        }
                    } else {
                        global(type, mapper);
                    }
                }
            }
            return this;
        }

        /** General registration; prefer the scope-specific methods. */
        @SuppressWarnings("unchecked")
        public <E extends Throwable> Builder add(Scope scope, String selector, Class<E> type,
                                                 ExceptionMapper<? super E> mapper) {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(mapper, "mapper");
            registrations.add(new Registration(scope, selector, type, (ExceptionMapper<Throwable>) mapper));
            return this;
        }

        public ExceptionHandlers build() {
            return registrations.isEmpty() ? EMPTY : new ExceptionHandlers(registrations);
        }

        private static <E extends Throwable> ExceptionMapper<E> adapt(Function<? super E, ? extends RuntimeException> fn) {
            Objects.requireNonNull(fn, "mapper");
            return (exception, context) -> fn.apply(exception);
        }

        @SuppressWarnings("unchecked")
        private static List<Class<? extends Throwable>> handledTypes(Method method, ReqHelmeExceptionHandler handler) {
            if (handler.value().length > 0) {
                return List.of(handler.value());
            }
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length == 0 || !Throwable.class.isAssignableFrom(parameters[0])) {
                throw new ReqHelmeConfigurationException("Cannot infer the handled exception type of " + method);
            }
            return List.of((Class<? extends Throwable>) parameters[0]);
        }

        private static ExceptionMapper<Throwable> methodMapper(Object advice, Method method) {
            Class<?>[] parameters = method.getParameterTypes();
            boolean withContext = parameters.length == 2 && parameters[1] == RequestContext.class;
            if (Modifier.isStatic(method.getModifiers()) || !(parameters.length == 1 || withContext)
                    || !Throwable.class.isAssignableFrom(parameters[0])
                    || !RuntimeException.class.isAssignableFrom(method.getReturnType())) {
                throw new ReqHelmeConfigurationException("Unsupported @ReqHelmeExceptionHandler signature: " + method
                        + " (expected RuntimeException m(E) or RuntimeException m(E, RequestContext))");
            }
            MethodHandle handle;
            try {
                handle = MethodHandles.publicLookup().unreflect(method).bindTo(advice);
            } catch (IllegalAccessException e) {
                throw new ReqHelmeConfigurationException("@ReqHelmeExceptionHandler method must be public: " + method, e);
            }
            Class<?> parameterType = parameters[0];
            return (exception, context) -> {
                if (!parameterType.isInstance(exception)) {
                    return null;
                }
                try {
                    return (RuntimeException) (withContext ? handle.invoke(exception, context) : handle.invoke(exception));
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new IllegalStateException("Exception handler failed: " + method, t);
                }
            };
        }
    }
}
