package com.projectt48.T10.captcha;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.projectt48.T10.interfaces.CaptchaVerifier;
import com.projectt48.logFacility.LogAPI;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Altcha (self-hosted proof-of-work CAPTCHA, https://altcha.org) for the version 3 widget
 * (CaptchaWidget): this server issues the challenge and checks the answer.
 */
public final class AltchaVerifier implements CaptchaVerifier {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final String HMAC_SHA256 = "HmacSHA256";

    /** The one algorithm this server issues, and so the one it accepts. */
    static final String ALGORITHM = "PBKDF2/SHA-256";

    /** PBKDF2 iterations per attempt — the value altcha's documentation uses. */
    static final int DEFAULT_COST = 5_000;

    /** What the derived key must start with: one zero byte — the library's own default. */
    static final String KEY_PREFIX = "00";

    private static final int KEY_LENGTH = 32;
    private static final int RANDOM_BYTES = 16;

    // What a payload may ask this server to derive.
    private static final int MAX_COST = 1_000_000;
    private static final int MAX_KEY_LENGTH = 64;
    private static final long MAX_COUNTER = 0xFFFF_FFFFL;
    private static final Pattern HEX_BYTES = Pattern.compile("(?:[0-9a-f]{2}){1,64}");
    private static final Pattern HEX_PREFIX = Pattern.compile("[0-9a-f]{1,64}");
    private static final Pattern UNSIGNED_INTEGER = Pattern.compile("0|[1-9][0-9]{0,17}");
    private static final Set<String> PARAMETER_NAMES =
            Set.of("algorithm", "cost", "expiresAt", "keyLength", "keyPrefix", "nonce", "salt");

    /** How long an issued challenge may be answered. */
    static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(10);

    /**
     * Challenges already answered — by signature, unique to each — with their expiry, kept until
     * then: the map holds at most the challenges answered within one lifetime.
     */
    private static final Map<String, Long> ANSWERED = new ConcurrentHashMap<>();

    private final String secretKey;
    private final int cost;

    public AltchaVerifier(String secretKey) {
        this(secretKey, DEFAULT_COST);
    }

    /** With another cost — for a test that solves challenges by the dozen. */
    AltchaVerifier(String secretKey, int cost) {
        this.secretKey = secretKey;
        this.cost = cost;
    }

    /** A new signed challenge for the widget, as JSON. */
    public String generateChallenge() throws GeneralSecurityException {
        return generateChallenge(Instant.now().plus(CHALLENGE_LIFETIME));
    }

    /** generateChallenge with the expiry given — for a test to issue one already expired. */
    String generateChallenge(Instant expiresAt) throws GeneralSecurityException {
        Parameters parameters = new Parameters(ALGORITHM, cost, expiresAt.getEpochSecond(), KEY_LENGTH,
                KEY_PREFIX, randomHex(), randomHex());
        String canonical = parameters.canonicalJson();
        return "{\"parameters\":" + canonical + ",\"signature\":\"" + hmacSha256Hex(canonical, secretKey) + "\"}";
    }

    @Override
    public boolean verify(String captchaToken, String clientIp) {
        if (secretKey == null || secretKey.isBlank() || captchaToken == null || captchaToken.isBlank()) {
            return false;
        }

        try {
            String decoded = new String(Base64.getDecoder().decode(captchaToken.trim()), StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(decoded);
            JsonObject payload = root.isJsonObject() ? root.getAsJsonObject() : null;
            JsonObject challenge = object(payload, "challenge");
            JsonObject solution = object(payload, "solution");
            Parameters parameters = Parameters.read(object(challenge, "parameters"));
            String signature = string(challenge, "signature");
            String counterText = integer(solution, "counter");
            String derivedKey = string(solution, "derivedKey");
            if (parameters == null || signature == null || counterText == null || derivedKey == null) {
                return false;
            }

            // Expiry first, as the library checks it: it travels in the signed parameters, so
            // nobody pushes it back without a signature this server never made.
            long now = Instant.now().getEpochSecond();
            if (now > parameters.expiresAt()) {
                return false;
            }

            // Authenticity: a challenge this server issued.
            if (!constantTimeEquals(hmacSha256Hex(parameters.canonicalJson(), secretKey), signature)) {
                return false;
            }

            // The work: the key derived for this counter, and a key that starts with the prefix.
            long counter = Long.parseLong(counterText);
            if (counter > MAX_COUNTER) {
                return false;
            }
            String recomputed = HEX.formatHex(pbkdf2Sha256(password(parameters.nonce(), counter),
                    HEX.parseHex(parameters.salt()), parameters.cost(), parameters.keyLength()));
            if (!recomputed.startsWith(parameters.keyPrefix()) || !constantTimeEquals(recomputed, derivedKey)) {
                return false;
            }

            // Once.
            ANSWERED.values().removeIf(expiry -> expiry < now);
            return ANSWERED.putIfAbsent(signature, parameters.expiresAt()) == null;

        } catch (IllegalArgumentException | JsonParseException e) {
            // Malformed token
            return false;
        } catch (GeneralSecurityException e) {
            LogAPI.warn("AltchaVerifier", "[T10] Échec technique de vérification Altcha : " + e);
            return false;
        }
    }

    /**
     * The parameters of a challenge — exactly those this server issues, nothing more: a key it
     * never signs could only be there to change what the signature covers.
     */
    private record Parameters(String algorithm, int cost, long expiresAt, int keyLength, String keyPrefix,
                              String nonce, String salt) {

        /**
         * The parameters of a payload, or null when they are not a challenge this server could have
         * issued.
         */
        static Parameters read(JsonObject json) {
            if (json == null || !PARAMETER_NAMES.equals(json.keySet())) {
                return null;
            }
            String algorithm = string(json, "algorithm");
            String cost = integer(json, "cost");
            String expiresAt = integer(json, "expiresAt");
            String keyLength = integer(json, "keyLength");
            String keyPrefix = string(json, "keyPrefix");
            String nonce = string(json, "nonce");
            String salt = string(json, "salt");
            if (!ALGORITHM.equals(algorithm) || cost == null || expiresAt == null || keyLength == null
                    || keyPrefix == null || !HEX_PREFIX.matcher(keyPrefix).matches()
                    || nonce == null || !HEX_BYTES.matcher(nonce).matches()
                    || salt == null || !HEX_BYTES.matcher(salt).matches()) {
                return null;
            }
            long costValue = Long.parseLong(cost);
            long keyLengthValue = Long.parseLong(keyLength);
            if (costValue < 1 || costValue > MAX_COST || keyLengthValue < 1 || keyLengthValue > MAX_KEY_LENGTH
                    || keyPrefix.length() > keyLengthValue * 2) {
                return null;
            }
            return new Parameters(algorithm, (int) costValue, Long.parseLong(expiresAt), (int) keyLengthValue,
                    keyPrefix, nonce, salt);
        }

        /** As the library signs them — JSON.stringify of the keys sorted. */
        String canonicalJson() {
            return "{\"algorithm\":\"" + algorithm + "\",\"cost\":" + cost + ",\"expiresAt\":" + expiresAt
                    + ",\"keyLength\":" + keyLength + ",\"keyPrefix\":\"" + keyPrefix + "\",\"nonce\":\"" + nonce
                    + "\",\"salt\":\"" + salt + "\"}";
        }
    }

    /**
     * The PBKDF2 password for one attempt: the nonce's bytes, then the counter as a big-endian
     * uint32.
     */
    static byte[] password(String nonceHex, long counter) {
        byte[] nonce = HEX.parseHex(nonceHex);
        return ByteBuffer.allocate(nonce.length + Integer.BYTES).put(nonce).putInt((int) counter).array();
    }

    /** PBKDF2-HMAC-SHA256 on raw bytes (RFC 8018). */
    static byte[] pbkdf2Sha256(byte[] password, byte[] salt, int iterations, int keyLength)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance(HMAC_SHA256);
        mac.init(new SecretKeySpec(password, HMAC_SHA256));
        int hashLength = mac.getMacLength();
        byte[] derived = new byte[keyLength];
        byte[] block = new byte[hashLength];
        for (int index = 1, offset = 0; offset < keyLength; index++, offset += hashLength) {
            mac.update(salt);
            byte[] u = mac.doFinal(ByteBuffer.allocate(Integer.BYTES).putInt(index).array());
            System.arraycopy(u, 0, block, 0, hashLength);
            for (int i = 1; i < iterations; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < hashLength; j++) {
                    block[j] ^= u[j];
                }
            }
            System.arraycopy(block, 0, derived, offset, Math.min(hashLength, keyLength - offset));
        }
        return derived;
    }

    private static String randomHex() {
        byte[] bytes = new byte[RANDOM_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    private static JsonObject object(JsonObject json, String key) {
        return (json != null && json.get(key) instanceof JsonObject value) ? value : null;
    }

    private static String string(JsonObject json, String key) {
        return (json != null && json.get(key) instanceof JsonPrimitive value && value.isString())
                ? value.getAsString() : null;
    }

    /**
     * A non-negative integer, as written in the JSON — null for anything else, a decimal included.
     */
    private static String integer(JsonObject json, String key) {
        if (json != null && json.get(key) instanceof JsonPrimitive value && value.isNumber()) {
            String text = value.getAsString();
            return UNSIGNED_INTEGER.matcher(text).matches() ? text : null;
        }
        return null;
    }

    static String hmacSha256Hex(String value, String secret) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(HMAC_SHA256);
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
        return HEX.formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
