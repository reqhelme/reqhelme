package io.github.reqhelme.client.remote;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;

import java.net.URI;

/**
 * One response of a remote operation: the submission acknowledgement or a status poll.
 *
 * @param uri     the URI that was requested
 * @param status  response status
 * @param headers response headers (read-only)
 * @param body    converted status body, or {@code null} when the response had none
 * @param <S>     status body type
 */
public record RemoteResponse<S>(URI uri, HttpStatus status, HttpHeaders headers, S body) {
}
