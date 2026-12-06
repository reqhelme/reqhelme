package io.github.reqhelme.client.transport;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.util.Arrays;
import java.util.Objects;

/**
 * Proxy configuration. Without explicit settings the JVM default {@link ProxySelector} is used
 * (system properties such as {@code https.proxyHost}). {@link #direct()} bypasses any inherited or
 * JVM proxy. Proxy credentials are sent only to the proxy, never to target servers.
 */
public final class ProxySettings {

    private static final ProxySettings JVM_DEFAULT = new ProxySettings(null, false, null, null);
    private static final ProxySettings DIRECT = new ProxySettings(null, true, null, null);

    private final ProxySelector selector;
    private final boolean direct;
    private final String username;
    private final char[] password;

    private ProxySettings(ProxySelector selector, boolean direct, String username, char[] password) {
        this.selector = selector;
        this.direct = direct;
        this.username = username;
        this.password = password;
    }

    /** Uses the JVM-wide proxy configuration. */
    public static ProxySettings jvmDefault() {
        return JVM_DEFAULT;
    }

    /** No proxy, even if one is configured for the JVM. */
    public static ProxySettings direct() {
        return DIRECT;
    }

    /** HTTP proxy (HTTPS targets are tunneled with CONNECT). */
    public static ProxySettings http(String host, int port) {
        Objects.requireNonNull(host, "host");
        return new ProxySettings(ProxySelector.of(InetSocketAddress.createUnresolved(host, port)), false, null, null);
    }

    /** Custom selector, e.g. for bypass rules. */
    public static ProxySettings selector(ProxySelector selector) {
        return new ProxySettings(Objects.requireNonNull(selector, "selector"), false, null, null);
    }

    /** Basic proxy authentication. The password is copied and never logged. */
    public ProxySettings credentials(String user, char[] secret) {
        if (direct) {
            throw new IllegalStateException("Direct connections have no proxy credentials");
        }
        return new ProxySettings(selector, false, Objects.requireNonNull(user, "user"),
                Objects.requireNonNull(secret, "secret").clone());
    }

    public ProxySelector selector() {
        return selector;
    }

    public boolean isDirect() {
        return direct;
    }

    public boolean isJvmDefault() {
        return !direct && selector == null;
    }

    public String username() {
        return username;
    }

    /** Copy of the proxy password, or {@code null}. */
    public char[] password() {
        return password == null ? null : password.clone();
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof ProxySettings p && selector == p.selector && direct == p.direct
                && Objects.equals(username, p.username) && Arrays.equals(password, p.password));
    }

    @Override
    public int hashCode() {
        return Objects.hash(System.identityHashCode(selector), direct, username);
    }

    @Override
    public String toString() {
        return direct ? "ProxySettings[direct]" : selector == null ? "ProxySettings[jvm]"
                : "ProxySettings[custom, authenticated=" + (username != null) + "]";
    }
}
