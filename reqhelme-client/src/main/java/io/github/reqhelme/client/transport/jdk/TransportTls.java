package io.github.reqhelme.client.transport.jdk;

import io.github.reqhelme.client.transport.TlsSettings;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.X509TrustManager;

/**
 * TLS material built from {@link TlsSettings} for transports other than the JDK one, so every
 * transport applies the same trust store, client certificate, verification switches and pins.
 */
public final class TransportTls {

    /**
     * @param context      SSL context to create sockets from
     * @param trustManager the trust manager inside {@code context}, which some HTTP libraries need separately
     */
    public record Material(SSLContext context, X509TrustManager trustManager) {
    }

    private TransportTls() {
    }

    /**
     * Material for the settings, or {@code null} when the JDK defaults apply. A caller-supplied
     * {@code SSLContext} is not covered here because its trust manager is not accessible.
     */
    public static Material material(TlsSettings tls) {
        return TlsContexts.material(tls);
    }

    /** Protocol and cipher restrictions, or {@code null} when none are configured. */
    public static SSLParameters parameters(SSLContext context, TlsSettings tls) {
        return TlsContexts.parameters(context, tls);
    }
}
