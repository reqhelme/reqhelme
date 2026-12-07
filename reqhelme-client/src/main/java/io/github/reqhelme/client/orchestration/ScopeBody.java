package io.github.reqhelme.client.orchestration;

/**
 * Work run inside a {@link RequestScope}.
 *
 * @param <T> result type
 * @param <X> checked exception the body may throw
 */
@FunctionalInterface
public interface ScopeBody<T, X extends Throwable> {

    T call() throws X;
}
