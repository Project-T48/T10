package com.projectt48.T10.captcha;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end validation of AltchaVerifier — the check its own javadoc asks for ("treat this class
 * as UNVERIFIED until manually tested end-to-end"). It was reimplemented from the published Altcha
 * protocol rather than the reference library, so the risk is twofold and both directions are
 * covered here: a byte-for-byte mistake making every legitimate solution fail (safe but broken),
 * or a signature check loose enough to accept a self-issued challenge (a spoofing path).
 * <p>
 * solveChallenge() below plays the widget's role: brute-force `number` until SHA-256(salt+number)
 * matches the issued challenge — exactly what the browser does, so a passing round-trip here means
 * the two halves genuinely agree.
 */
class AltchaVerifierTest {

    private static final Gson GSON = new Gson();
    private static final String SECRET = "test-altcha-secret-key";

    @Test
    @DisplayName("A challenge solved the way the widget solves it is accepted")
    void solvedChallengeIsAccepted() throws Exception {
        AltchaVerifier verifier = new AltchaVerifier(SECRET);

        JsonObject challenge = GSON.fromJson(verifier.generateChallenge(), JsonObject.class);
        String token = solveChallenge(challenge);

        assertTrue(verifier.verify(token, null),
                "Une solution calculée exactement comme le widget doit être acceptée");
    }

    @Test
    @DisplayName("A challenge is never issued with the answer in it")
    void challengeNeverLeaksTheAnswer() throws Exception {
        String raw = new AltchaVerifier(SECRET).generateChallenge();
        JsonObject challenge = GSON.fromJson(raw, JsonObject.class);

        // Handing out `number` would leave nothing to prove — the whole proof-of-work would be
        // decorative. Explicitly asserted because it's a silent, total bypass if it regresses.
        assertFalse(challenge.has("number"), "Le challenge ne doit jamais contenir le nombre à trouver");
        assertNotNull(challenge.get("challenge"), "Le challenge doit porter le hash cible");
        assertNotNull(challenge.get("salt"), "Le challenge doit porter le sel");
        assertNotNull(challenge.get("signature"), "Le challenge doit porter sa signature HMAC");
    }

    @Test
    @DisplayName("A self-issued challenge is rejected: solving alone proves nothing")
    void selfIssuedChallengeIsRejected() throws Exception {
        // The core spoofing scenario the javadoc warns about: an attacker picks their own
        // (salt, number), computes a perfectly valid proof-of-work for it, and submits it without
        // this server ever having issued anything. Only the HMAC signature check stops that.
        String salt = "00112233445566778899aabbccddeeff";
        long number = 42L;
        String forgedChallenge = sha256Hex(salt + number);

        JsonObject payload = new JsonObject();
        payload.addProperty("algorithm", "SHA-256");
        payload.addProperty("challenge", forgedChallenge);
        payload.addProperty("number", String.valueOf(number));
        payload.addProperty("salt", salt);
        payload.addProperty("signature", "deadbeef");

        assertFalse(new AltchaVerifier(SECRET).verify(encode(payload), null),
                "Un challenge fabriqué par le client, jamais émis par ce serveur, doit être refusé");
    }

    @Test
    @DisplayName("A challenge issued under another secret is rejected")
    void challengeFromAnotherSecretIsRejected() throws Exception {
        // Realm A issues, realm B verifies: B must refuse. This is what broke silently in
        // production when AltchaChallengeServlet signed with a stale secret after an admin edit.
        JsonObject challenge = GSON.fromJson(new AltchaVerifier("secret-of-realm-A").generateChallenge(), JsonObject.class);
        String token = solveChallenge(challenge);

        assertFalse(new AltchaVerifier("secret-of-realm-B").verify(token, null),
                "Un challenge signé avec un autre secret ne doit pas être accepté");
    }

    @Test
    @DisplayName("A wrong answer is rejected even with a genuine signature")
    void wrongNumberIsRejected() throws Exception {
        AltchaVerifier verifier = new AltchaVerifier(SECRET);
        JsonObject challenge = GSON.fromJson(verifier.generateChallenge(), JsonObject.class);

        JsonObject payload = challenge.deepCopy();
        payload.addProperty("number", "-1"); // never the solution: generateChallenge draws in [0, maxnumber]

        assertFalse(verifier.verify(encode(payload), null),
                "Une signature valide ne doit pas suffire : la preuve de travail doit aussi tenir");
    }

    @Test
    @DisplayName("A tampered salt is rejected")
    void tamperedSaltIsRejected() throws Exception {
        AltchaVerifier verifier = new AltchaVerifier(SECRET);
        JsonObject challenge = GSON.fromJson(verifier.generateChallenge(), JsonObject.class);
        JsonObject solved = GSON.fromJson(
                new String(Base64.getDecoder().decode(solveChallenge(challenge)), StandardCharsets.UTF_8),
                JsonObject.class);

        solved.addProperty("salt", "ffffffffffffffffffffffffffffffff");

        assertFalse(verifier.verify(encode(solved), null),
                "Modifier le sel après résolution doit invalider la preuve de travail");
    }

    @Test
    @DisplayName("Malformed or incomplete tokens are rejected without throwing")
    void malformedTokensAreRejected() {
        AltchaVerifier verifier = new AltchaVerifier(SECRET);

        assertFalse(verifier.verify(null, null), "token null");
        assertFalse(verifier.verify("", null), "token vide");
        assertFalse(verifier.verify("not-valid-base64!!!", null), "base64 invalide");
        assertFalse(verifier.verify(Base64.getEncoder().encodeToString(
                "not json".getBytes(StandardCharsets.UTF_8)), null), "JSON invalide");

        JsonObject incomplete = new JsonObject();
        incomplete.addProperty("challenge", "abc"); // salt/number/signature manquants
        assertFalse(verifier.verify(encode(incomplete), null), "champs obligatoires manquants");
    }

    @Test
    @DisplayName("A verifier with no secret configured accepts nothing")
    void missingSecretAcceptsNothing() throws Exception {
        // Fail closed: a realm whose Altcha secret was never configured must reject, never
        // pass-through.
        JsonObject challenge = GSON.fromJson(new AltchaVerifier(SECRET).generateChallenge(), JsonObject.class);
        String token = solveChallenge(challenge);

        assertFalse(new AltchaVerifier(null).verify(token, null), "secret null");
        assertFalse(new AltchaVerifier("").verify(token, null), "secret vide");
    }

    // ===== Widget simulation =====

    /**
     * Brute-forces the challenge exactly as the browser widget does, then packages the result the
     * way it submits it (base64 of the payload JSON, with `number` added).
     */
    private static String solveChallenge(JsonObject challenge) throws Exception {
        String salt = challenge.get("salt").getAsString();
        String target = challenge.get("challenge").getAsString();
        long maxNumber = challenge.get("maxnumber").getAsLong();

        for (long candidate = 0; candidate <= maxNumber; candidate++) {
            if (sha256Hex(salt + candidate).equals(target)) {
                JsonObject payload = challenge.deepCopy();
                payload.addProperty("number", String.valueOf(candidate));
                return encode(payload);
            }
        }
        throw new AssertionError("Challenge insoluble dans [0, " + maxNumber
                + "] — generateChallenge et la vérification ne partagent pas la même construction de hash");
    }

    private static String sha256Hex(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String encode(JsonObject payload) {
        return Base64.getEncoder().encodeToString(GSON.toJson(payload).getBytes(StandardCharsets.UTF_8));
    }
}
