package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/** A transport-level failure (DNS, connect, TLS, I/O, protocol). The original cause is preserved. */
public class TransportException extends ReqHelmeException {

    /** Failure category. */
    public enum Kind {
        DNS, CONNECT, TLS, IO, PROTOCOL
    }

    private final Kind kind;

    public TransportException(Kind kind, String message, Throwable cause, String requestId, ExecutionPhase phase,
                              RemoteOutcome remoteOutcome) {
        super(kind + " failure: " + message, cause, requestId, phase, remoteOutcome);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
