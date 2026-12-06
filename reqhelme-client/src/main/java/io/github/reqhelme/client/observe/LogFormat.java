package io.github.reqhelme.client.observe;

/** Output formats for request summaries. */
public enum LogFormat {
    /** Multi-line table, readable during local development. */
    TABLE,
    /** Multi-line tree of phases. */
    TREE,
    /** One line per request. */
    COMPACT,
    /** One line of JSON per request, for log shipping. */
    JSON,
    /** Indented JSON. */
    PRETTY_JSON
}
