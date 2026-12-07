package io.github.reqhelme.client.stream;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.time.Duration;

/**
 * Reads a {@code text/event-stream} response (WHATWG HTML server-sent events).
 *
 * <pre>{@code
 * try (EventStream<ServerSentEvent> events = ServerSentEvents.open(
 *         client.get().uri("/prices").timeout(Duration.ofHours(1)))) {
 *     for (ServerSentEvent event : events) {
 *         handle(event.event(), event.data());
 *     }
 * }
 * }</pre>
 *
 * <p>The request's timeout bounds the whole stream, so give streaming requests a long one. An error
 * status fails before any event is read; a wrong content type fails with
 * {@link StreamFormatException}. An event the server sends to report an error after the
 * {@code 200} is an ordinary event here; check {@link ServerSentEvent#event()} for it.
 */
public final class ServerSentEvents {

    private static final char BOM = '﻿';
    private static final char COLON = ':';
    private static final char SPACE = ' ';
    private static final char NUL = 0;
    private static final String FIELD_EVENT = "event";
    private static final String FIELD_DATA = "data";
    private static final String FIELD_ID = "id";
    private static final String FIELD_RETRY = "retry";

    private ServerSentEvents() {
    }

    public static EventStream<ServerSentEvent> open(ReqHelmeClient.RequestHeadersSpec<?> request) {
        return open(request, StreamLimits.DEFAULTS);
    }

    public static EventStream<ServerSentEvent> open(ReqHelmeClient.RequestHeadersSpec<?> request,
                                                    StreamLimits limits) {
        return Streams.open(request, limits, MediaType.TEXT_EVENT_STREAM, (clientRequest, response) -> {
            Parser parser = new Parser(limits.maxEventBytes());
            EventStream<ServerSentEvent> stream = new EventStream<>(clientRequest, response, limits, parser::next);
            parser.stream = stream;
            return stream;
        });
    }

    /** Event assembly state; used by the single reading thread. */
    private static final class Parser {
        private final int maxEventBytes;
        private final StringBuilder data = new StringBuilder();
        private EventStream<ServerSentEvent> stream;
        private String eventType;
        private String lastId;
        private Duration retry;
        private boolean first = true;

        Parser(int maxEventBytes) {
            this.maxEventBytes = maxEventBytes;
        }

        ServerSentEvent next(LineReader reader) throws IOException {
            String line;
            while ((line = reader.readLine()) != null) {
                if (first) {
                    first = false;
                    if (!line.isEmpty() && line.charAt(0) == BOM) {
                        line = line.substring(1);
                    }
                }
                if (line.isEmpty()) {
                    ServerSentEvent event = dispatch();
                    stream.sseState(lastId, retry);
                    if (event != null) {
                        return event;
                    }
                    continue;
                }
                if (line.charAt(0) == COLON) {
                    continue;
                }
                int colon = line.indexOf(COLON);
                String field = colon < 0 ? line : line.substring(0, colon);
                String value = colon < 0 ? "" : line.substring(colon + 1);
                if (!value.isEmpty() && value.charAt(0) == SPACE) {
                    value = value.substring(1);
                }
                apply(field, value);
            }
            return null;
        }

        private void apply(String field, String value) throws IOException {
            switch (field) {
                case FIELD_EVENT -> eventType = value;
                case FIELD_DATA -> {
                    if (data.length() + value.length() + 1 > maxEventBytes) {
                        throw new LineReader.LineTooLongException(maxEventBytes);
                    }
                    data.append(value).append('\n');
                }
                case FIELD_ID -> {
                    if (value.indexOf(NUL) < 0) {
                        lastId = value;
                    }
                }
                case FIELD_RETRY -> {
                    if (!value.isEmpty() && value.chars().allMatch(Character::isDigit)) {
                        try {
                            retry = Duration.ofMillis(Long.parseLong(value));
                        } catch (NumberFormatException ignored) {
                            // out of range: ignored like any malformed field
                        }
                    }
                }
                default -> {
                    // unknown fields are ignored per the specification
                }
            }
        }

        private ServerSentEvent dispatch() {
            if (data.isEmpty()) {
                eventType = null;
                return null;
            }
            String payload = data.substring(0, data.length() - 1);
            data.setLength(0);
            String type = eventType == null || eventType.isEmpty() ? ServerSentEvent.DEFAULT_EVENT : eventType;
            eventType = null;
            return new ServerSentEvent(lastId, type, payload, retry);
        }
    }
}
