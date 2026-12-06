package io.reqhelme.client.internal;

import io.reqhelme.client.error.ResponseErrorHandler;
import io.reqhelme.client.http.HttpStatus;

import java.util.function.Predicate;

record StatusHandler(Predicate<HttpStatus> predicate, ResponseErrorHandler handler) {
}
