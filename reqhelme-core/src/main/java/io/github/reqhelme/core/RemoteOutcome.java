package io.github.reqhelme.core;

/**
 * What is known about the effect on the remote side. Never asserted from local evidence alone:
 * a local timeout after the request may have been sent is {@link #UNKNOWN}, not a failure.
 */
public enum RemoteOutcome {
    /** The request was definitely not handed to the network. Safe to retry from a remote perspective. */
    NOT_SENT,
    /** The remote side confirmed success. */
    SUCCESS,
    /** The remote side accepted the request for later processing (e.g. HTTP 202). Not completion. */
    ACCEPTED,
    /** A remote operation is known to be still in progress. */
    PENDING,
    /** The request may or may not have been processed. Requires reconciliation before blind resubmission. */
    UNKNOWN,
    /** The remote side reported failure. */
    FAILED,
    /** The operation was cancelled locally; the remote effect is described separately. */
    CANCELLED
}
