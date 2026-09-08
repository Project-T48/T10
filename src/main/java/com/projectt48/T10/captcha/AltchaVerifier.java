package com.projectt48.T10.captcha;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.projectt48.T10.interfaces.CaptchaVerifier;
import com.projectt48.logFacility.LogAPI;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Altcha (self-hosted proof-of-work CAPTCHA, https://altcha.org) server-side verification.
 * Unlike Turnstile, Altcha has no external siteverify endpoint — the challenge is generated and
 * verified entirely on this server, using a shared HMAC secret (captchaSecretKey).
 * <p>
 * REIMPLEMENTED FROM THE PUBLISHED ALTCHA PROTOCOL, NOT FROM THE REFERENCE altcha-lib — this
 * codebase has no dependency on it. Verify against altcha-lib's own test vectors / a real
 * widget round-trip before relying on this in production; a subtly wrong byte-for-byte detail
 * here (e.g. exact string concatenated before hashing) would silently make every solution look
 * invalid (safe failure) or, worse, could be a spoofing path if the signature check is
 * anything less than exact — treat this class as UNVERIFIED until manually tested end-to-end.
 * <p>
 * Payload (base64 JSON, submitted by the widget as captchaToken): algorithm, challenge
 * (hex SHA-x of salt+number), number (the solved value), salt, signature (hex
 * HMAC-SHA256(challenge, secret) — proves this server issued the challenge), took (optional).
 */
public final class AltchaVerifier implements CaptchaVerifier {

    private static final Gson GSON = new Gson();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final long DEFAULT_MAX_NUMBER = 100_000L; // proof-of-work difficulty ceiling

    private final String secretKey;

    public AltchaVerifier(String secretKey) {
        this.secretKey = secretKey;
    }

    /**
     * Issues a new challenge for the widget to solve — the counterpart to verify(), since
     * Altcha (unlike Turnstile) has no external provider to issue challenges; this server does
     * it. The widget brute-forces `number` in [0, maxnumber] until SHA-256(salt+number) ==
     * challenge, then submits the whole thing back (plus signature, unchanged) as captchaToken.
     * Never send the picked number itself to the client — only "here's the target hash and the
     * range to search," or there is nothing left to prove.
     */
    public String generateChallenge() throws GeneralSecurityException {
        byte[] saltBytes = new byte[16];
        SECURE_RANDOM.nextBytes(saltBytes);
        String salt = HexFormat.of().formatHex(saltBytes);

        long number = (long) (SECURE_RANDOM.nextDouble() * DEFAULT_MAX_NUMBER);
        String challenge = hexDigest("SHA-256", salt + number);
        String signature = hexHmacSha256(challenge, secretKey);

        JsonObject json = new JsonObject();
        json.addProperty("algorithm", "SHA-256");
        json.addProperty("challenge", challenge);
        json.addProperty("salt", salt);
        json.addProperty("signature", signature);
        json.addProperty("maxnumber", DEFAULT_MAX_NUMBER);
        return GSON.toJson(json);
    }

    @Override
    public boolean verify(String captchaToken, String clientIp) {
        if (secretKey == null || secretKey.isBlank() || captchaToken == null || captchaToken.isBlank()) {
            return false;
        }

        try {
            String decoded = new String(Base64.getDecoder().decode(captchaToken), StandardCharsets.UTF_8);
            JsonObject payload = GSON.fromJson(decoded, JsonObject.class);
            if (payload == null) {
                return false;
            }

            String algorithm = optString(payload, "algorithm", "SHA-256");
            String challenge = optString(payload, "challenge", null);
            String number = optString(payload, "number", null);
            String salt = optString(payload, "salt", null);
            String signature = optString(payload, "signature", null);
            if (challenge == null || number == null || salt == null || signature == null) {
                return false;
            }

            // Proof-of-work: salt+number must hash to the claimed challenge.
            String recomputedChallenge = hexDigest(algorithm, salt + number);
            if (!constantTimeEquals(recomputedChallenge, challenge)) {
                return false;
            }

            // Authenticity: the challenge must be one this server actually issued (HMAC over
            // the challenge with our own secret) — without this check, a client could solve an
            // arbitrary self-chosen (salt, number) pair without ever being issued a challenge.
            String recomputedSignature = hexHmacSha256(challenge, secretKey);
            return constantTimeEquals(recomputedSignature, signature);

        } catch (IllegalArgumentException | JsonParseException e) {
            // Malformed token — not an error worth logging loudly. Both types are needed and
            // neither covers the other: Base64.getDecoder() throws IllegalArgumentException,
            // while Gson throws JsonSyntaxException (a JsonParseException, i.e. a plain
            // RuntimeException). Catching only the former let a malformed-JSON token propagate
            // an exception out of verify() instead of simply failing the captcha.
            return false;
        } catch (GeneralSecurityException e) {
            LogAPI.warn("AltchaVerifier", "[T10] Échec technique de vérification Altcha : " + e);
            return false;
        }
    }

    private static String optString(JsonObject json, String key, String fallback) {
        return (json.has(key) && !json.get(key).isJsonNull()) ? json.get(key).getAsString() : fallback;
    }

    private static String hexDigest(String algorithm, String value) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hexHmacSha256(String value, String secret) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
