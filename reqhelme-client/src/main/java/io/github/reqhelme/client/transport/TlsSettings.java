package io.github.reqhelme.client.transport;

import javax.net.ssl.SSLContext;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * TLS configuration. The defaults are secure: JVM trust store, certificate and hostname
 * verification on, JVM default protocols and cipher suites. No configuration is needed for
 * ordinary HTTPS.
 *
 * <p>Certificate verification and hostname verification are independent. Turning either off
 * exposes the connection to interception and impersonation; prefer a custom trust store or a
 * private CA. Insecure settings are logged once, when the transport is created.
 *
 * <p>Use either a ready {@link SSLContext} or trust/key stores, not both. Verification switches
 * and pins need ReqHelme to build the context itself, so they cannot be combined with a custom
 * {@code SSLContext}. Conflicting settings fail when the client is built.
 *
 * <p>Immutable. Equality compares the {@code SSLContext} and key stores by identity and everything
 * else by value. Equal settings share one connection pool, and different settings never share
 * connections.
 */
public final class TlsSettings {

    private static final TlsSettings DEFAULTS = new TlsSettings(null, null, null, null, true, true, List.of(),
            List.of(), Set.of());

    private final SSLContext sslContext;
    private final KeyStore trustStore;
    private final KeyStore keyStore;
    private final char[] keyPassword;
    private final boolean verifyCertificates;
    private final boolean verifyHostname;
    private final List<String> protocols;
    private final List<String> cipherSuites;
    private final Set<String> pins;

    private TlsSettings(SSLContext sslContext, KeyStore trustStore, KeyStore keyStore, char[] keyPassword,
                        boolean verifyCertificates, boolean verifyHostname, List<String> protocols,
                        List<String> cipherSuites, Set<String> pins) {
        this.sslContext = sslContext;
        this.trustStore = trustStore;
        this.keyStore = keyStore;
        this.keyPassword = keyPassword;
        this.verifyCertificates = verifyCertificates;
        this.verifyHostname = verifyHostname;
        this.protocols = protocols;
        this.cipherSuites = cipherSuites;
        this.pins = pins;
    }

    public static TlsSettings defaults() {
        return DEFAULTS;
    }

    /** Uses an existing context as-is (never copied or modified). */
    public TlsSettings sslContext(SSLContext context) {
        return new TlsSettings(Objects.requireNonNull(context, "context"), trustStore, keyStore, keyPassword,
                verifyCertificates, verifyHostname, protocols, cipherSuites, pins);
    }

    /** Trusts the certificates in this store instead of the JVM defaults (e.g. a private CA). */
    public TlsSettings trustStore(KeyStore store) {
        return new TlsSettings(sslContext, Objects.requireNonNull(store, "store"), keyStore, keyPassword,
                verifyCertificates, verifyHostname, protocols, cipherSuites, pins);
    }

    /** Client certificate and key for mutual TLS. The password is copied and never logged. */
    public TlsSettings keyStore(KeyStore store, char[] password) {
        return new TlsSettings(sslContext, trustStore, Objects.requireNonNull(store, "store"),
                password == null ? new char[0] : password.clone(), verifyCertificates, verifyHostname, protocols,
                cipherSuites, pins);
    }

    /** {@code false} accepts any certificate chain. Insecure; for controlled environments only. */
    public TlsSettings verifyCertificates(boolean verify) {
        return new TlsSettings(sslContext, trustStore, keyStore, keyPassword, verify, verifyHostname, protocols,
                cipherSuites, pins);
    }

    /** {@code false} skips matching the certificate to the host name. Insecure. */
    public TlsSettings verifyHostname(boolean verify) {
        return new TlsSettings(sslContext, trustStore, keyStore, keyPassword, verifyCertificates, verify, protocols,
                cipherSuites, pins);
    }

    /** Enabled protocols, e.g. {@code "TLSv1.3"}. Empty means JVM defaults. */
    public TlsSettings protocols(String... enabled) {
        return new TlsSettings(sslContext, trustStore, keyStore, keyPassword, verifyCertificates, verifyHostname,
                List.of(enabled), cipherSuites, pins);
    }

    public TlsSettings cipherSuites(String... enabled) {
        return new TlsSettings(sslContext, trustStore, keyStore, keyPassword, verifyCertificates, verifyHostname,
                protocols, List.of(enabled), pins);
    }

    /**
     * Public key pins: {@code "sha256/<base64 of SHA-256 over SubjectPublicKeyInfo>"}. The chain must
     * pass normal validation and contain at least one pinned key.
     */
    public TlsSettings pins(String... sha256Pins) {
        for (String pin : sha256Pins) {
            if (!pin.startsWith("sha256/")) {
                throw new IllegalArgumentException("Pins must start with 'sha256/'");
            }
        }
        return new TlsSettings(sslContext, trustStore, keyStore, keyPassword, verifyCertificates, verifyHostname,
                protocols, cipherSuites, Set.of(sha256Pins));
    }

    public SSLContext sslContext() {
        return sslContext;
    }

    public KeyStore trustStore() {
        return trustStore;
    }

    public KeyStore keyStore() {
        return keyStore;
    }

    /** Copy of the key password. */
    public char[] keyPassword() {
        return keyPassword == null ? null : keyPassword.clone();
    }

    public boolean verifyCertificates() {
        return verifyCertificates;
    }

    public boolean verifyHostname() {
        return verifyHostname;
    }

    public List<String> protocols() {
        return protocols;
    }

    public List<String> cipherSuites() {
        return cipherSuites;
    }

    public Set<String> pins() {
        return pins;
    }

    public boolean isInsecure() {
        return !verifyCertificates || !verifyHostname;
    }

    public boolean isDefault() {
        return equals(DEFAULTS);
    }

    /** Fails on contradictory combinations. */
    public void validate() {
        if (sslContext != null && (trustStore != null || keyStore != null)) {
            throw new IllegalStateException("Configure either an SSLContext or trust/key stores, not both");
        }
        if (sslContext != null && (isInsecure() || !pins.isEmpty())) {
            throw new IllegalStateException("Verification switches and pins cannot be combined with a custom "
                    + "SSLContext; configure trust/key stores instead");
        }
        if (!verifyCertificates && !pins.isEmpty()) {
            throw new IllegalStateException("Pins require certificate verification");
        }
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof TlsSettings t && sslContext == t.sslContext && trustStore == t.trustStore
                && keyStore == t.keyStore && Arrays.equals(keyPassword, t.keyPassword)
                && verifyCertificates == t.verifyCertificates && verifyHostname == t.verifyHostname
                && protocols.equals(t.protocols) && cipherSuites.equals(t.cipherSuites) && pins.equals(t.pins));
    }

    @Override
    public int hashCode() {
        return Objects.hash(System.identityHashCode(sslContext), System.identityHashCode(trustStore),
                System.identityHashCode(keyStore), verifyCertificates, verifyHostname, protocols, cipherSuites, pins);
    }

    /** Never includes passwords or key material. */
    @Override
    public String toString() {
        return "TlsSettings[verifyCertificates=" + verifyCertificates + ", verifyHostname=" + verifyHostname
                + ", customContext=" + (sslContext != null) + ", trustStore=" + (trustStore != null)
                + ", clientCertificate=" + (keyStore != null) + ", protocols=" + protocols
                + ", pins=" + pins.size() + "]";
    }
}
