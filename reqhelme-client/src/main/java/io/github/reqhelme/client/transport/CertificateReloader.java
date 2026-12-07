package io.github.reqhelme.client.transport;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Keeps client certificates (mutual TLS) and trusted certificates current without a restart: the
 * key store and trust store files are re-read when they change on disk.
 *
 * <pre>{@code
 * CertificateReloader certificates = CertificateReloader.builder()
 *         .keyStore(Path.of("/etc/certs/client.p12"), () -> password.toCharArray())
 *         .trustStore(Path.of("/etc/certs/ca.p12"), () -> trustPassword.toCharArray())
 *         .build();
 * ReqHelmeClient client = ReqHelmeClient.builder().sslContext(certificates.sslContext()).build();
 * }</pre>
 *
 * <p>Files are checked at most once per {@code checkInterval} (default 1 minute), during TLS
 * handshakes, so there is no background thread; {@link #reload()} checks immediately. A file that
 * cannot be read or parsed (for example half-written) is ignored and the previous material stays in
 * use; {@link #lastError()} reports it. New TLS handshakes use the new material; connections already
 * in the pool keep the certificate they were opened with until they close. Write new files with an
 * atomic move so a reload never sees a partial file.
 *
 * <p>Passwords come from suppliers, are read only while loading and are wiped afterwards.
 * Thread-safe.
 */
public final class CertificateReloader {

    private static final String TLS = "TLS";
    private static final String DEFAULT_TYPE = "PKCS12";

    private final Source keySource;
    private final Source trustSource;
    private final long checkIntervalNanos;
    private final ReloadingKeyManager keyManager;
    private final ReloadingTrustManager trustManager;
    private final SSLContext context;
    private final ReentrantLock reloadLock = new ReentrantLock();
    private volatile long lastCheckNanos;
    private volatile Exception lastError;

    private CertificateReloader(Builder builder) throws GeneralSecurityException, IOException {
        this.keySource = builder.keySource;
        this.trustSource = builder.trustSource;
        this.checkIntervalNanos = builder.checkInterval.toNanos();
        this.keyManager = keySource == null ? null : new ReloadingKeyManager(loadKeyManager(keySource.load()));
        this.trustManager = new ReloadingTrustManager(loadTrustManager(trustSource == null ? null : trustSource.load()));
        this.lastCheckNanos = System.nanoTime();
        this.context = SSLContext.getInstance(TLS);
        context.init(keyManager == null ? null : new X509ExtendedKeyManager[]{keyManager},
                new X509ExtendedTrustManager[]{trustManager}, null);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The context to give to the client; it stays the same object across reloads. */
    public SSLContext sslContext() {
        return context;
    }

    /**
     * Re-reads files that changed since they were last loaded.
     *
     * @return {@code true} if anything was replaced
     */
    public boolean reload() {
        reloadLock.lock();
        try {
            return reloadLocked();
        } finally {
            reloadLock.unlock();
        }
    }

    private boolean reloadLocked() {
        lastCheckNanos = System.nanoTime();
        boolean changed = false;
        try {
            if (keySource != null && keySource.changed()) {
                keyManager.delegate = loadKeyManager(keySource.load());
                changed = true;
            }
            if (trustSource != null && trustSource.changed()) {
                trustManager.delegate = loadTrustManager(trustSource.load());
                changed = true;
            }
            lastError = null;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            lastError = e;
        }
        return changed;
    }

    /** Why the last reload attempt failed, if it did; the previous material is still in use. */
    public Optional<Exception> lastError() {
        return Optional.ofNullable(lastError);
    }

    private void maybeReload() {
        if (System.nanoTime() - lastCheckNanos >= checkIntervalNanos) {
            reload();
        }
    }

    private static X509ExtendedKeyManager loadKeyManager(Loaded loaded) throws GeneralSecurityException {
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        try {
            factory.init(loaded.store(), loaded.password());
        } finally {
            loaded.wipe();
        }
        for (var manager : factory.getKeyManagers()) {
            if (manager instanceof X509ExtendedKeyManager extended) {
                return extended;
            }
        }
        throw new GeneralSecurityException("No X509 key manager for the key store");
    }

    private static X509ExtendedTrustManager loadTrustManager(Loaded loaded) throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        try {
            factory.init(loaded == null ? null : loaded.store());
        } finally {
            if (loaded != null) {
                loaded.wipe();
            }
        }
        for (var manager : factory.getTrustManagers()) {
            if (manager instanceof X509ExtendedTrustManager extended) {
                return extended;
            }
        }
        throw new GeneralSecurityException("No X509 trust manager for the trust store");
    }

    private record Loaded(KeyStore store, char[] password) {
        void wipe() {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }

    /** One key or trust store file and the version of it currently loaded. */
    private static final class Source {
        private final Path path;
        private final Supplier<char[]> password;
        private final String type;
        private FileTime loadedModified;
        private long loadedSize = -1;

        Source(Path path, Supplier<char[]> password, String type) {
            this.path = path;
            this.password = password;
            this.type = type;
        }

        boolean changed() throws IOException {
            return !Files.getLastModifiedTime(path).equals(loadedModified) || Files.size(path) != loadedSize;
        }

        Loaded load() throws IOException, GeneralSecurityException {
            FileTime modified = Files.getLastModifiedTime(path);
            long size = Files.size(path);
            char[] secret = password == null ? null : password.get();
            KeyStore store = KeyStore.getInstance(type);
            try (InputStream in = Files.newInputStream(path)) {
                store.load(in, secret);
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                if (secret != null) {
                    Arrays.fill(secret, '\0');
                }
                throw e;
            }
            loadedModified = modified;
            loadedSize = size;
            return new Loaded(store, secret);
        }
    }

    private final class ReloadingKeyManager extends X509ExtendedKeyManager {
        private volatile X509ExtendedKeyManager delegate;

        ReloadingKeyManager(X509ExtendedKeyManager delegate) {
            this.delegate = delegate;
        }

        private X509ExtendedKeyManager current() {
            maybeReload();
            return delegate;
        }

        @Override
        public String[] getClientAliases(String keyType, Principal[] issuers) {
            return current().getClientAliases(keyType, issuers);
        }

        @Override
        public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
            return current().chooseClientAlias(keyType, issuers, socket);
        }

        @Override
        public String chooseEngineClientAlias(String[] keyType, Principal[] issuers, SSLEngine engine) {
            return current().chooseEngineClientAlias(keyType, issuers, engine);
        }

        @Override
        public String[] getServerAliases(String keyType, Principal[] issuers) {
            return delegate.getServerAliases(keyType, issuers);
        }

        @Override
        public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
            return delegate.chooseServerAlias(keyType, issuers, socket);
        }

        @Override
        public X509Certificate[] getCertificateChain(String alias) {
            return delegate.getCertificateChain(alias);
        }

        @Override
        public PrivateKey getPrivateKey(String alias) {
            return delegate.getPrivateKey(alias);
        }
    }

    private final class ReloadingTrustManager extends X509ExtendedTrustManager {
        private volatile X509ExtendedTrustManager delegate;

        ReloadingTrustManager(X509ExtendedTrustManager delegate) {
            this.delegate = delegate;
        }

        private X509ExtendedTrustManager current() {
            maybeReload();
            return delegate;
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            current().checkServerTrusted(chain, authType, socket);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            current().checkServerTrusted(chain, authType, engine);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            current().checkServerTrusted(chain, authType);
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
            return delegate.getAcceptedIssuers();
        }
    }

    public static final class Builder {
        private Source keySource;
        private Source trustSource;
        private Duration checkInterval = Duration.ofMinutes(1);

        private Builder() {
        }

        /** PKCS#12 key store with the client certificate and private key. */
        public Builder keyStore(Path path, Supplier<char[]> password) {
            return keyStore(path, password, DEFAULT_TYPE);
        }

        public Builder keyStore(Path path, Supplier<char[]> password, String type) {
            this.keySource = new Source(Objects.requireNonNull(path, "path"), Objects.requireNonNull(password, "password"),
                    Objects.requireNonNull(type, "type"));
            return this;
        }

        /** PKCS#12 trust store; without one the JDK's default trusted certificates apply. */
        public Builder trustStore(Path path, Supplier<char[]> password) {
            return trustStore(path, password, DEFAULT_TYPE);
        }

        public Builder trustStore(Path path, Supplier<char[]> password, String type) {
            this.trustSource = new Source(Objects.requireNonNull(path, "path"), password, Objects.requireNonNull(type, "type"));
            return this;
        }

        public Builder checkInterval(Duration interval) {
            Objects.requireNonNull(interval, "interval");
            if (interval.isNegative()) {
                throw new IllegalArgumentException("interval must not be negative");
            }
            this.checkInterval = interval;
            return this;
        }

        /**
         * Loads the stores now; invalid files fail here rather than at the first request.
         *
         * @throws IllegalStateException if a store cannot be loaded
         */
        public CertificateReloader build() {
            if (keySource == null && trustSource == null) {
                throw new IllegalStateException("Configure a key store, a trust store or both");
            }
            try {
                return new CertificateReloader(this);
            } catch (IOException | GeneralSecurityException e) {
                throw new IllegalStateException("Could not load certificates: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public String toString() {
        return "CertificateReloader[" + (keySource == null ? "" : "key " + keySource.path.getFileName())
                + (trustSource == null ? "" : " trust " + trustSource.path.getFileName()) + ", checked "
                + Instant.now().minusNanos(System.nanoTime() - lastCheckNanos) + "]";
    }
}
