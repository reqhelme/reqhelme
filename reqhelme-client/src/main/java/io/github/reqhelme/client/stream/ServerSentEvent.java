package io.github.reqhelme.client.stream;

import java.time.Duration;

/**
 * One server-sent event.
 *
 * @param id    the event's {@code id}, or the last id seen on the stream, or {@code null}
 * @param event the event type; {@code "message"} when the server sent none
 * @param data  the data lines joined with {@code \n}
 * @param retry the reconnection delay the server asked for with this event, or {@code null}
 */
public record ServerSentEvent(String id, String event, String data, Duration retry) {

    public static final String DEFAULT_EVENT = "message";
}
