package io.github.reqhelme.core;

/**
 * Local admission priority: which waiting request gets the next free permit of a client, group or
 * origin limiter. It does not change anything on the remote server. Waiting requests age, so lower
 * priorities are delayed under pressure but not starved.
 */
public enum RequestPriority {
    CRITICAL,
    HIGH,
    NORMAL,
    LOW
}
