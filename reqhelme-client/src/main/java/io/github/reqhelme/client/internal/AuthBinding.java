package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.http.HostPattern;

import java.net.URI;
import java.util.List;

/** A client's auth provider and the destinations it may send credentials to. */
record AuthBinding(AuthProvider provider, List<HostPattern> hosts) {

    boolean allows(URI uri) {
        for (HostPattern host : hosts) {
            if (host.matches(uri)) {
                return true;
            }
        }
        return false;
    }
}
