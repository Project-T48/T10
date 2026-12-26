package com.projectt48.T10.testing;

import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.globalEncryptCore.enumClass.enumHybridSuite;
import com.projectt48.globalEncryptCore.model.hybridWrapped;
import com.projectt48.globalEncryptCore.model.modelRawKeyPair;
import com.projectt48.globalEncryptCore.part.common;
import com.projectt48.globalEncryptCore.part.cryptoEngine;
import com.projectt48.globalEncryptVector.api.channel.channelClientVerifier;
import com.projectt48.globalEncryptVector.api.hybrid.hybridKeys;
import com.projectt48.globalEncryptVector.api.remote.remoteKeyException;
import com.projectt48.globalEncryptVector.api.remote.remoteKeyHandler;
import com.projectt48.globalEncryptVector.api.remote.remoteKeyTcpServer;
import com.projectt48.globalEncryptVector.api.remote.remoteUnwrapRequest;
import com.projectt48.globalEncryptVector.api.remote.remoteWrapRequest;
import com.projectt48.globalEncryptVector.api.remote.remoteWrapResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.UUID;

/**
 * A key server as T10 meets one, on vector alone: one application, one zone, one hybrid key that can be
 * replaced — without a Prism. A replaced key is refused at once, as after a compromise.
 */
public final class FakeKeyServer implements AutoCloseable {

    private static final String ZONE = "t10-zone";
    private static final String APPLICATION = "t10-app";
    /** RSA-4096 takes seconds: two identities are enough for every test. */
    private static final hybridKeys FIRST = identity();
    private static final hybridKeys SECOND = identity();

    private final modelRawKeyPair zoneKey = cryptoEngine.generateEd25519KeyPair();
    private final String secret = UUID.randomUUID().toString();
    private volatile hybridKeys inService = FIRST;
    private volatile boolean revoked;
    private volatile boolean storeSilent;
    private int port;
    private remoteKeyTcpServer server;

    public FakeKeyServer() throws Exception {
        start();
    }

    private static hybridKeys identity() {
        try {
            common.ensureBouncyCastleProvider();
            KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA", "BC");
            rsa.initialize(4096);
            KeyPair classic = rsa.generateKeyPair();
            return hybridKeys.identity(ZONE, classic, KeyPairGenerator.getInstance("ML-KEM-1024", "BC").generateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Starts it, on the port it had. */
    public void start() throws Exception {
        remoteKeyHandler handler = new remoteKeyHandler() {
            @Override
            public remoteWrapResult wrap(String principal, remoteWrapRequest request) throws remoteKeyException {
                throw new remoteKeyException(remoteKeyException.reason.UNSUPPORTED, "Hybrid only.");
            }

            @Override
            public byte[] unwrap(String principal, remoteUnwrapRequest request) throws remoteKeyException {
                throw new remoteKeyException(remoteKeyException.reason.UNSUPPORTED, "Hybrid only.");
            }

            @Override
            public hybridWrapped wrapHybrid(String principal, enumHybridSuite suite, byte[] content) throws Exception {
                requireStore();
                return inService.wrap(suite, content);
            }

            @Override
            public byte[] unwrapHybrid(String principal, hybridWrapped envelope) throws Exception {
                requireStore();
                try {
                    return inService.unwrap(envelope);
                } catch (Exception replaced) {
                    throw new remoteKeyException(remoteKeyException.reason.UNKNOWN_KEY, "The key was replaced.");
                }
            }

            private void requireStore() throws remoteKeyException {
                if (storeSilent) {
                    throw new remoteKeyException(remoteKeyException.reason.SERVER_ERROR, "The store does not answer.");
                }
            }
        };
        server = remoteKeyTcpServer.start(new InetSocketAddress("127.0.0.1", port), zoneKey,
                channelClientVerifier.sharedSecrets(id -> APPLICATION.equals(id) && !revoked
                        ? secret.getBytes(StandardCharsets.UTF_8) : null), handler, 5_000);
        port = server.port();
    }

    public void stop() {
        try {
            server.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Replaces the key, the former one refused at once. */
    public void replaceKey() {
        inService = inService == FIRST ? SECOND : FIRST;
    }

    public void revoke(boolean value) {
        revoked = value;
    }

    public void silenceStore(boolean value) {
        storeSilent = value;
    }

    public KeyServerSettings settings() {
        return new KeyServerSettings("tcp://127.0.0.1:" + port, APPLICATION, ZONE, secret,
                Base64.getEncoder().encodeToString(zoneKey.publicKey()));
    }

    @Override
    public void close() {
        stop();
    }
}
