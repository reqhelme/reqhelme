package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.error.ResponseErrorHandler;
import io.github.reqhelme.client.http.HttpStatus;

import java.util.function.Predicate;

record StatusHandler(Predicate<HttpStatus> predicate, ResponseErrorHandler handler) {
}
