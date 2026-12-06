package io.github.reqhelme.client.http;

/**
 * HTTP status code. Any three-digit code is preserved, including codes unknown to this library.
 *
 * @param value the numeric status code (100-999)
 */
public record HttpStatus(int value) {

    public static final HttpStatus OK = new HttpStatus(200);
    public static final HttpStatus CREATED = new HttpStatus(201);
    public static final HttpStatus ACCEPTED = new HttpStatus(202);
    public static final HttpStatus NO_CONTENT = new HttpStatus(204);
    public static final HttpStatus NOT_MODIFIED = new HttpStatus(304);
    public static final HttpStatus BAD_REQUEST = new HttpStatus(400);
    public static final HttpStatus UNAUTHORIZED = new HttpStatus(401);
    public static final HttpStatus FORBIDDEN = new HttpStatus(403);
    public static final HttpStatus NOT_FOUND = new HttpStatus(404);
    public static final HttpStatus CONFLICT = new HttpStatus(409);
    public static final HttpStatus TOO_MANY_REQUESTS = new HttpStatus(429);
    public static final HttpStatus INTERNAL_SERVER_ERROR = new HttpStatus(500);
    public static final HttpStatus BAD_GATEWAY = new HttpStatus(502);
    public static final HttpStatus SERVICE_UNAVAILABLE = new HttpStatus(503);
    public static final HttpStatus GATEWAY_TIMEOUT = new HttpStatus(504);

    public HttpStatus {
        if (value < 100 || value > 999) {
            throw new IllegalArgumentException("Status code must be a three-digit number: " + value);
        }
    }

    public static HttpStatus of(int value) {
        return switch (value) {
            case 200 -> OK;
            case 204 -> NO_CONTENT;
            case 404 -> NOT_FOUND;
            case 500 -> INTERNAL_SERVER_ERROR;
            default -> new HttpStatus(value);
        };
    }

    public boolean is1xxInformational() {
        return value / 100 == 1;
    }

    public boolean is2xxSuccessful() {
        return value / 100 == 2;
    }

    public boolean is3xxRedirection() {
        return value / 100 == 3;
    }

    public boolean is4xxClientError() {
        return value / 100 == 4;
    }

    public boolean is5xxServerError() {
        return value / 100 == 5;
    }

    /** 4xx or 5xx. */
    public boolean isError() {
        return is4xxClientError() || is5xxServerError();
    }

    /** Whether the code belongs to a series defined by RFC 9110 (1xx-5xx). */
    public boolean isKnownSeries() {
        return value >= 100 && value < 600;
    }

    /** Reason phrase for common codes; empty string when unknown (never invented). */
    public String reasonPhrase() {
        return switch (value) {
            case 100 -> "Continue";
            case 200 -> "OK";
            case 201 -> "Created";
            case 202 -> "Accepted";
            case 204 -> "No Content";
            case 301 -> "Moved Permanently";
            case 302 -> "Found";
            case 303 -> "See Other";
            case 304 -> "Not Modified";
            case 307 -> "Temporary Redirect";
            case 308 -> "Permanent Redirect";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 406 -> "Not Acceptable";
            case 408 -> "Request Timeout";
            case 409 -> "Conflict";
            case 412 -> "Precondition Failed";
            case 415 -> "Unsupported Media Type";
            case 422 -> "Unprocessable Content";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            case 501 -> "Not Implemented";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            case 504 -> "Gateway Timeout";
            default -> "";
        };
    }

    @Override
    public String toString() {
        String phrase = reasonPhrase();
        return phrase.isEmpty() ? Integer.toString(value) : value + " " + phrase;
    }
}
