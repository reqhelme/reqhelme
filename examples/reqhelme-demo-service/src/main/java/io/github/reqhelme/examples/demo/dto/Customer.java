package io.github.reqhelme.examples.demo.dto;

/** The demo service's own view of a downstream customer. */
public record Customer(long id, String name, String tier) {
}
