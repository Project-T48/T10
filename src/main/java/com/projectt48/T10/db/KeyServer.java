package com.projectt48.T10.db;

import com.projectt48.T10.enums.KeyServerProblem;
import com.projectt48.T10.exceptions.KeyServerException;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.globalEncryptCore.enumClass.enumChannelSuite;
import com.projectt48.globalEncryptCore.enumClass.enumHybridSuite;
import com.projectt48.globalEncryptCore.model.parameterRemoteKeyServer;
import com.projectt48.globalEncryptVector.api.channel.channelException;
import com.projectt48.globalEncryptVector.api.globalEncrypt;
import com.projectt48.globalEncryptVector.api.hybrid.hybridKeys;
import com.projectt48.globalEncryptVector.api.remote.remoteKeyClient;
import com.projectt48.globalEncryptVector.api.remote.remoteKeyException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * The key server as T10 uses it: it seals a few bytes, and opens them again. Through vector alone, over
 * the channel that is post-quantum like the keys — T10 does not depend on Prism.
 */
final class KeyServer implements AutoCloseable {

    /** Short: a screen or a start waits for it, and the caller tries again. */
    private static final int CONNECT_MILLIS = 3_000;
    private static final int ANSWER_MILLIS = 8_000;
    private static final int PROBE_BYTES = 32;

    private final remoteKeyClient client;
    private final hybridKeys keys;

    private KeyServer(remoteKeyClient client) {
        this.client = client;
        this.keys = hybridKeys.remote(client);
    }

    /** Nothing is sent before the first operation. */
    static KeyServer at(KeyServerSettings settings) {
        KeyServerSettings checked = settings.checked();
        return new KeyServer(remoteKeyClient.create(parameterRemoteKeyServer.builder(URI.create(checked.endpoint()))
                .pinServerKey(checked.rawZoneKey())
                .sharedSecret(checked.application(), checked.secret().getBytes(StandardCharsets.UTF_8))
                .channelSuite(enumChannelSuite.HYBRID_MLKEM1024)
                .serverName(checked.zone())
                .timeouts(CONNECT_MILLIS, ANSWER_MILLIS)
                .retries(1, 0)
                .build()));
    }

    /** @throws KeyServerException with why it could not */
    byte[] seal(byte[] secret) {
        try {
            return globalEncrypt.encryptHybrid(secret, enumHybridSuite.AES, keys);
        } catch (RuntimeException e) {
            throw refused(e);
        }
    }

    /** @throws KeyServerException with why it could not */
    byte[] open(byte[] sealed) {
        try {
            return globalEncrypt.decryptHybrid(sealed, keys);
        } catch (RuntimeException e) {
            throw refused(e);
        }
    }

    /**
     * Seals, and gives the result only once it opened to the same: what T10 keeps is never something the
     * server could not open.
     */
    byte[] sealChecked(byte[] secret) {
        byte[] sealed = seal(secret);
        if (!MessageDigest.isEqual(secret, open(sealed))) {
            throw new KeyServerException(KeyServerProblem.SERVER_ERROR,
                    "[T10] The key server did not give back what it sealed.", null);
        }
        return sealed;
    }

    /** Whether it serves T10, tried on random bytes. */
    void probe() {
        byte[] random = new byte[PROBE_BYTES];
        new SecureRandom().nextBytes(random);
        sealChecked(random);
    }

    @Override
    public void close() {
        client.close();
    }

    /**
     * By name: the application supplies vector, and one more recent than T10's gives reasons T10 was not
     * compiled with (1.13 tells a missing, a lost and a replaced key apart).
     */
    static KeyServerProblem problemOf(String reason) {
        return switch (reason) {
            case "UNAVAILABLE" -> KeyServerProblem.UNREACHABLE;
            case "REFUSED" -> KeyServerProblem.REFUSED;
            case "UNKNOWN_KEY", "NO_KEY", "KEY_LOST", "KEY_REPLACED" -> KeyServerProblem.UNKNOWN_KEY;
            case "SERVER_ERROR" -> KeyServerProblem.SERVER_ERROR;
            default -> KeyServerProblem.UNSUPPORTED;
        };
    }

    private static KeyServerException refused(RuntimeException failure) {
        if (failure instanceof KeyServerException already) {
            return already;
        }
        // Neither the channel nor the server said anything: it failed here.
        KeyServerProblem problem = KeyServerProblem.LOCAL;
        String why = failure.getMessage();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof channelException) {
                problem = KeyServerProblem.REFUSED;
                why = cause.getMessage();
                break;
            }
            if (cause instanceof remoteKeyException server) {
                problem = problemOf(server.reason().name());
                why = server.getMessage();
                // A refused channel is told as unavailable, with its reason behind: looked at next.
            }
        }
        return new KeyServerException(problem, "[T10] Key server: " + why, failure);
    }
}
