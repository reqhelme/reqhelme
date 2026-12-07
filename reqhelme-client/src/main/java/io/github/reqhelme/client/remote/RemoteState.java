package io.github.reqhelme.client.remote;

/** State of a remote operation as reported by the server. */
public enum RemoteState {
    /** Accepted or still running; keep polling. */
    PENDING,
    /** Finished successfully. */
    SUCCEEDED,
    /** Finished with a failure reported by the server. */
    FAILED
}
