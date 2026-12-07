package io.github.reqhelme.client.transport.jdk;

import io.github.reqhelme.client.transport.TlsSettings;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.IDN;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Builds JSSE contexts for {@link TlsSettings}. */
final class TlsContexts {

    private static final System.Logger LOG = System.getLogger(TlsContexts.class.getName());

    private TlsContexts() {
    }

    /** Context to use, or {@code null} for the JDK default. */
    static SSLContext context(TlsSettings tls) {
        if (tls.sslContext() != null) {
            return tls.sslContext();
        }
        TransportTls.Material material = material(tls);
        return material == null ? null : material.context();
    }

    /** Context plus the trust manager that enforces the settings, or {@code null} for JDK defaults. */
    static TransportTls.Material material(TlsSettings tls) {
        boolean needsCustom = tls.trustStore() != null || tls.keyStore() != null || tls.isInsecure()
                || !tls.pins().isEmpty();
        if (!needsCustom) {
            return null;
        }
        if (tls.isInsecure()) {
            LOG.log(System.Logger.Level.WARNING, "Insecure TLS configuration in use: verifyCertificates={0}, "
                    + "verifyHostname={1}. Connections can be intercepted.", tls.verifyCertificates(),
                    tls.verifyHostname());
        }
        try {
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(tls.trustStore());
            X509ExtendedTrustManager base = null;
            for (TrustManager tm : tmf.getTrustManagers()) {
                if (tm instanceof X509ExtendedTrustManager extended) {
                    base = extended;
                    break;
                }
            }
            if (base == null) {
                throw new IllegalStateException("No X509ExtendedTrustManager available");
            }
            KeyManager[] keyManagers = null;
            if (tls.keyStore() != null) {
                KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                char[] password = tls.keyPassword();
                try {
                    kmf.init(tls.keyStore(), password);
                } finally {
                    java.util.Arrays.fill(password, '\0');
                }
                keyManagers = kmf.getKeyManagers();
            }
            PolicyTrustManager policy = new PolicyTrustManager(base, tls);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keyManagers, new TrustManager[]{policy}, null);
            return new TransportTls.Material(context, policy);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create TLS context: " + e.getClass().getSimpleName(), e);
        }
    }

    static SSLParameters parameters(SSLContext context, TlsSettings tls) {
        if (tls.protocols().isEmpty() && tls.cipherSuites().isEmpty()) {
            return null;
        }
        SSLParameters parameters = (context != null ? context : defaultContext()).getDefaultSSLParameters();
        if (!tls.protocols().isEmpty()) {
            parameters.setProtocols(tls.protocols().toArray(String[]::new));
        }
        if (!tls.cipherSuites().isEmpty()) {
            parameters.setCipherSuites(tls.cipherSuites().toArray(String[]::new));
        }
        return parameters;
    }

    private static SSLContext defaultContext() {
        try {
            return SSLContext.getDefault();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Applies the verification switches and pins. Chain validation without hostname checking uses
     * the two-argument {@code checkServerTrusted}; hostname checking without chain validation uses
     * {@link #matchesHost}.
     */
    static final class PolicyTrustManager extends X509ExtendedTrustManager {
        private final X509ExtendedTrustManager delegate;
        private final boolean verifyCertificates;
        private final boolean verifyHostname;
        private final Set<String> pins;

        PolicyTrustManager(X509ExtendedTrustManager delegate, TlsSettings tls) {
            this.delegate = delegate;
            this.verifyCertificates = tls.verifyCertificates();
            this.verifyHostname = tls.verifyHostname();
            this.pins = tls.pins();
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            check(chain, authType, engine == null ? null : engine.getHandshakeSession(),
                    engine == null ? null : engine.getPeerHost(), engine);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            if (verifyCertificates && verifyHostname) {
                delegate.checkServerTrusted(chain, authType, socket);
                checkPins(chain);
                return;
            }
            check(chain, authType, null, socket == null ? null : socket.getInetAddress().getHostName(), null);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (verifyCertificates) {
                delegate.checkServerTrusted(chain, authType);
                checkPins(chain);
            }
        }

        private void check(X509Certificate[] chain, String authType, SSLSession session, String peerHost,
                           SSLEngine engine) throws CertificateException {
            if (verifyCertificates && verifyHostname && engine != null) {
                delegate.checkServerTrusted(chain, authType, engine);
            } else if (verifyCertificates) {
                delegate.checkServerTrusted(chain, authType);
            }
            if (!verifyCertificates && verifyHostname) {
                String host = sniHost(session, peerHost);
                if (host == null || chain.length == 0 || !matchesHost(chain[0], host)) {
                    throw new CertificateException("Certificate does not match host");
                }
            }
            if (verifyCertificates) {
                checkPins(chain);
            }
        }

        private void checkPins(X509Certificate[] chain) throws CertificateException {
            if (pins.isEmpty()) {
                return;
            }
            for (X509Certificate certificate : chain) {
                if (pins.contains("sha256/" + spkiSha256(certificate))) {
                    return;
                }
            }
            throw new CertificateException("Certificate chain does not contain a pinned public key");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType, socket);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType, engine);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return verifyCertificates ? delegate.getAcceptedIssuers() : new X509Certificate[0];
        }
    }

    private static String sniHost(SSLSession session, String peerHost) {
        if (session instanceof javax.net.ssl.ExtendedSSLSession extended) {
            List<SNIServerName> names = extended.getRequestedServerNames();
            for (SNIServerName name : names) {
                if (name instanceof SNIHostName hostName) {
                    return hostName.getAsciiName();
                }
            }
        }
        return peerHost;
    }

    /** RFC 6125 style matching against subjectAltName (DNS and IP); wildcards only in the left-most label. */
    static boolean matchesHost(X509Certificate certificate, String host) {
        String target = IDN.toASCII(host.endsWith(".") ? host.substring(0, host.length() - 1) : host)
                .toLowerCase(Locale.ROOT);
        Collection<List<?>> names;
        try {
            names = certificate.getSubjectAlternativeNames();
        } catch (CertificateParsingException e) {
            return false;
        }
        if (names == null) {
            return false;
        }
        for (List<?> entry : names) {
            int type = (Integer) entry.get(0);
            String value = String.valueOf(entry.get(1)).toLowerCase(Locale.ROOT);
            if (type == 7 && value.equals(target)) {
                return true;
            }
            if (type == 2 && dnsMatches(value, target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean dnsMatches(String pattern, String host) {
        if (!pattern.startsWith("*.")) {
            return pattern.equals(host);
        }
        int firstDot = host.indexOf('.');
        return firstDot > 0 && host.substring(firstDot + 1).equals(pattern.substring(2));
    }

    static String spkiSha256(X509Certificate certificate) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded());
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** For tests: whether a trust manager accepts any chain. */
    static boolean acceptsAnyChain(X509TrustManager manager) {
        return manager instanceof PolicyTrustManager policy && !policy.verifyCertificates;
    }
}
