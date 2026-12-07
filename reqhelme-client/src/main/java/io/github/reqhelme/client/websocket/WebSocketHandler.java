package io.github.reqhelme.client.websocket;

/**
 * Receives events of one {@link WebSocketSession}. Calls for a session never overlap, and the next
 * message is requested only after the previous call returned, so a slow handler slows the sender
 * down instead of filling memory. Exceptions thrown by a handler close the session with status
 * 1011 and are reported to {@link #onError}.
 */
public interface WebSocketHandler {

    default void onOpen(WebSocketSession session) {
    }

    /** A complete text message (fragments are joined, up to {@code maxMessageBytes}). */
    default void onText(WebSocketSession session, String message) {
    }

    /** A complete binary message (fragments are joined, up to {@code maxMessageBytes}). */
    default void onBinary(WebSocketSession session, byte[] message) {
    }

    /** The connection closed, normally or not; called exactly once. */
    default void onClose(WebSocketSession session, int statusCode, String reason) {
    }

    /**
     * A failure: transport error, idle timeout ({@code ReqHelmeTimeoutException} with kind
     * {@code STREAM_IDLE}), oversized message ({@code StreamFormatException}) or a handler exception.
     * {@link #onClose} follows.
     */
    default void onError(WebSocketSession session, Throwable error) {
    }
}
