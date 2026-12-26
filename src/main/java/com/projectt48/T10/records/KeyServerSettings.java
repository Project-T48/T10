package com.projectt48.T10.records;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * How T10 reaches its key server, a Prism (docs/PLAN-PRISM.md): the address of its hybrid port and what
 * Prism gives when the application is created. Give T10 a zone of its own — every application of a zone
 * opens what is sealed for it.
 *
 * @param endpoint {@code tcp://host:port}, the hybrid port
 * @param application the application's identifier
 * @param zone its security zone
 * @param secret its secret, absent from {@link #toString()}
 * @param zonePublicKey the zone's Ed25519 public key in base64, X.509 or raw: how T10 knows it talks to
 * the real server
 */
public record KeyServerSettings(String endpoint, String application, String zone, String secret,
                                String zonePublicKey) implements Serializable {

    /** What precedes the 32 bytes of an Ed25519 public key in its X.509 form. */
    private static final byte[] ED25519_X509 = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
    private static final int RAW_KEY = 32;
    /** What the channel asks of a shared secret. */
    private static final int MIN_SECRET_BYTES = 32;

    /**
     * What Prism exports for an application, in JSON, with the address it does not know. Its fields are
     * read by name: the document names a class of Prism's, which T10 does not have.
     *
     * @throws IllegalArgumentException if the document is not one, or lacks a field
     */
    public static KeyServerSettings fromExport(String endpoint, String json) {
        try {
            JsonObject document = JsonParser.parseString(json).getAsJsonObject();
            JsonObject fields = document.has("exportImport")
                    ? document.getAsJsonObject("exportImport").getAsJsonObject("dataModel") : document;
            return new KeyServerSettings(endpoint, text(fields, "idClient"), text(fields, "zoneId"),
                    text(fields, "secretId"), text(fields, "zonePublicKey")).checked();
        } catch (IllegalStateException | NullPointerException | com.google.gson.JsonParseException e) {
            // Not the cause: it could quote the document, which holds the secret.
            throw new IllegalArgumentException("[T10] This is not an application exported by Prism in JSON.");
        }
    }

    private static @Nullable String text(JsonObject fields, String name) {
        JsonElement value = fields.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    /**
     * The same, its spaces trimmed, once everything needed is there.
     *
     * @throws IllegalArgumentException naming what is wrong, never the secret
     */
    public KeyServerSettings checked() {
        KeyServerSettings clean = new KeyServerSettings(required(endpoint, "address"),
                required(application, "application identifier"), required(zone, "zone"), required(secret, "secret"),
                required(zonePublicKey, "zone public key"));
        URI address;
        try {
            address = URI.create(clean.endpoint);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("[T10] Key server address unreadable: " + clean.endpoint + ".");
        }
        if (!"tcp".equalsIgnoreCase(address.getScheme()) || address.getHost() == null || address.getPort() < 1
                || address.getPort() > 65535) {
            throw new IllegalArgumentException("[T10] Key server address refused: " + clean.endpoint
                    + ". Expected: tcp://host:port, the hybrid port of Prism.");
        }
        if (clean.secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("[T10] Key server secret too short: " + MIN_SECRET_BYTES
                    + " characters at least, as Prism gives it.");
        }
        clean.rawZoneKey();
        return clean;
    }

    private static String required(@Nullable String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("[T10] Key server " + what + " missing.");
        }
        return value.strip();
    }

    /** The 32 bytes of the zone's public key. */
    public byte[] rawZoneKey() {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(zonePublicKey);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("[T10] Zone public key unreadable: base64 expected.");
        }
        if (key.length == RAW_KEY) {
            return key;
        }
        if (key.length == ED25519_X509.length + RAW_KEY
                && Arrays.equals(key, 0, ED25519_X509.length, ED25519_X509, 0, ED25519_X509.length)) {
            return Arrays.copyOfRange(key, ED25519_X509.length, key.length);
        }
        throw new IllegalArgumentException("[T10] Zone public key refused: an Ed25519 public key is expected.");
    }

    /** The same with another secret. */
    public KeyServerSettings withSecret(String other) {
        return new KeyServerSettings(endpoint, application, zone, other, zonePublicKey);
    }

    @Override
    public String toString() {
        return "KeyServerSettings[endpoint=" + endpoint + ", application=" + application + ", zone=" + zone + "]";
    }
}
