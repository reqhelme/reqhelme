package io.github.reqhelme.client;

import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.ClientResponse;

import java.io.IOException;

/**
 * Raw response passed to exchange callbacks (equivalent of RestClient's
 * {@code ConvertibleClientHttpResponse}). Status handlers are intentionally not applied in
 * exchange mode; deadline, cancellation, security and cleanup still are.
 */
public interface ConvertibleResponse extends ClientResponse {

    /** Converts the body with the client's (and request's) converters; {@code null} when empty. */
    <T> T bodyTo(Class<T> bodyType) throws IOException;

    <T> T bodyTo(TypeRef<T> bodyType) throws IOException;

    /** Creates (does not throw) the exception the default status handling would raise for this response. */
    HttpStatusException createException() throws IOException;
}
