package io.github.reqhelme.core;

/** Why a logical operation was cancelled. The first reason wins. */
public enum CancellationReason {
    /** The caller cancelled (e.g. {@code Future.cancel}). Not recovered by fallbacks by default. */
    CALLER,
    /** The hard deadline expired. */
    DEADLINE,
    /** The calling thread was interrupted. */
    INTERRUPTED,
    /** The owning client or executor is shutting down. */
    SHUTDOWN,
    /** A parent operation (scope, group, sequence) was cancelled or failed fast. */
    PARENT
}
