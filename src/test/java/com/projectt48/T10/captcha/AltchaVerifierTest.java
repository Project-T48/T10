package com.projectt48.T10.captcha;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AltchaVerifier against the Altcha 3 protocol, in both directions: a byte-for-byte mistake would make
 * every legitimate answer fail (safe but broken), a loose check would accept answers nobody worked for.
 * <p>
 * Two witnesses that the Java side speaks the same protocol as the widget: a payload produced by altcha
 * 3.2.2's own library (createChallenge then solveChallenge, run in a browser), and solve() below, which
 * searches counters exactly as the widget's workers do.
 */
class AltchaVerifierTest {

    private static final String SECRET = "test-altcha-secret-key";

    /** Low enough to solve dozens of challenges in a test; the protocol is the same at any cost. */
    private static final int TEST_COST = 10;

    /**
     * Produced by altcha 3.2.2's library — createChallenge({algorithm: 'PBKDF2/SHA-256', cost: 5000,
     * hmacSignatureSecret: REFERENCE_SECRET, expiresAt: 4102444800}), solveChallenge, then encoded as the
     * widget encodes its payload. Counter 90; expires in 2100.
     */
    private static final String REFERENCE_SECRET = "t10-altcha-reference-secret";
    private static final String REFERENCE_PAYLOAD = "eyJjaGFsbGVuZ2UiOnsicGFyYW1ldGVycyI6eyJhbGdvcml0aG0iOiJQQktERjIvU0hBLTI1NiIsImNvc3QiOjUwMDAsImV4cGlyZXNBdCI6NDEwMjQ0NDgwMCwia2V5TGVuZ3RoIjozMiwia2V5UHJlZml4IjoiMDAiLCJub25jZSI6IjdiMDllMWYxOWJiYTcyM2Y2N2FjNTMwM2UwNDUyNDkxIiwic2FsdCI6Ijg3Mjg4YjAzZjUxMTY0NDYyMTNiODQ5OTYxMzc2ODQ1In0sInNpZ25hdHVyZSI6IjBkNmY4ZmIyMmQ0ZGIxYzBlYjQyYmUzM2UwMGJkZGZiYmE4OGMxOGQxOTZjYWMwMDVmYmQ1MmI4NGU1Y2FmYzYifSwic29sdXRpb24iOnsiY291bnRlciI6OTAsImRlcml2ZWRLZXkiOiIwMGNhMGVhODZmNWNkNTg0YTFkZGNlYjM2ZGM1NjNhYjY2N2YzY2U2ZDFkMWMwMjNiNjU3ZmQ4OGI5NTNiYzg2IiwidGltZSI6MjczLjd9fQ==";

    /**
     * Produced by the altcha 3.2.2 widget itself — loaded from CaptchaWidget's pinned address with its
     * integrity hash, given a challenge from the library (same secret, expiresAt 4102444800), then asked to
     * verify(): its web workers searched the counter, and this is the payload its statechange event carried.
     */
    private static final String WIDGET_PAYLOAD = "eyJjaGFsbGVuZ2UiOnsicGFyYW1ldGVycyI6eyJhbGdvcml0aG0iOiJQQktERjIvU0hBLTI1NiIsImNvc3QiOjUwMDAsImV4cGlyZXNBdCI6NDEwMjQ0NDgwMCwia2V5TGVuZ3RoIjozMiwia2V5UHJlZml4IjoiMDAiLCJub25jZSI6IjZiNzllZjczNTdhZWY4ZmI3Y2JiMzU3ZGRlZDdhYzEwIiwic2FsdCI6IjEzODVkNjkyN2Y1MjYwYTFlZmFjNzQyM2RiZDhjODVmIn0sInNpZ25hdHVyZSI6IjQyOWVmNjljMzAwNjQ2MDU4MzgxM2EwZTYzOWU1MjFiNTVlNzlkYTIzMGU1N2QyMjUyZmRiMTY0YTZmMDk0ZmEifSwic29sdXRpb24iOnsiY291bnRlciI6MTM2LCJkZXJpdmVkS2V5IjoiMDA4MjUyNWRjNWI0YmI1NzdjZDBmZGE1ODUwYWYxNmI1Y2E1MjZiN2Q3MzQ5NzYxYTI4Mjk5MjNlZTAzMDNmMCIsInRpbWUiOjQwOH19";

    private static final String FAR_FUTURE = "4102444800";

    private static AltchaVerifier verifier() {
        return new AltchaVerifier(SECRET, TEST_COST);
    }

    @Test
    @DisplayName("A payload produced by altcha's own library is accepted")
    void libraryPayloadIsAccepted() {
        assertTrue(new AltchaVerifier(REFERENCE_SECRET).verify(REFERENCE_PAYLOAD, null),
                "Une réponse produite par la bibliothèque d'Altcha 3 doit être acceptée");
    }

    @Test
    @DisplayName("A payload produced by the Altcha 3 widget, web workers and all, is accepted")
    void widgetPayloadIsAccepted() {
        assertTrue(new AltchaVerifier(REFERENCE_SECRET).verify(WIDGET_PAYLOAD, null),
                "La réponse que le widget envoie réellement doit être acceptée");
    }

    @Test
    @DisplayName("The key derivation is PBKDF2-HMAC-SHA256, as the JDK computes it")
    void derivationMatchesTheJdk() throws Exception {
        // 64 bytes: two PBKDF2 blocks, so the block counter is exercised too.
        byte[] ours = AltchaVerifier.pbkdf2Sha256("mot de passe".getBytes(StandardCharsets.UTF_8),
                "sel".getBytes(StandardCharsets.UTF_8), 1000, 64);
        byte[] jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec("mot de passe".toCharArray(), "sel".getBytes(StandardCharsets.UTF_8), 1000, 64 * 8))
                .getEncoded();

        assertArrayEquals(jdk, ours);
    }

    @Test
    @DisplayName("A challenge solved the way the widget solves it is accepted")
    void solvedChallengeIsAccepted() throws Exception {
        AltchaVerifier verifier = verifier();

        assertTrue(verifier.verify(solve(verifier.generateChallenge()), null),
                "Une solution calculée exactement comme le widget doit être acceptée");
    }

    @Test
    @DisplayName("A challenge at the production cost is solved and accepted")
    void productionCostChallengeIsAccepted() throws Exception {
        AltchaVerifier verifier = new AltchaVerifier(SECRET);
        String challenge = verifier.generateChallenge();

        assertEquals(AltchaVerifier.DEFAULT_COST, parameters(challenge).get("cost").getAsInt());
        assertTrue(verifier.verify(solve(challenge), null));
    }

    @Test
    @DisplayName("A challenge carries what to search for and its expiry, never the answer")
    void challengeCarriesNoAnswer() throws Exception {
        String raw = verifier().generateChallenge();
        JsonObject challenge = JsonParser.parseString(raw).getAsJsonObject();
        JsonObject parameters = challenge.getAsJsonObject("parameters");

        assertEquals(Set.of("parameters", "signature"), challenge.keySet());
        assertEquals(Set.of("algorithm", "cost", "expiresAt", "keyLength", "keyPrefix", "nonce", "salt"),
                parameters.keySet(), "Ni compteur ni clé dérivée : il ne resterait rien à prouver");
        assertEquals(AltchaVerifier.ALGORITHM, parameters.get("algorithm").getAsString());
        assertEquals(AltchaVerifier.KEY_PREFIX, parameters.get("keyPrefix").getAsString());
        long remaining = parameters.get("expiresAt").getAsLong() - Instant.now().getEpochSecond();
        assertTrue(remaining > 0 && remaining <= AltchaVerifier.CHALLENGE_LIFETIME.toSeconds(),
                "L'échéance doit tomber dans la durée de vie d'un défi : " + remaining + " s");
    }

    @Test
    @DisplayName("A key that does not start with the prefix is refused, though the library accepts it")
    void keyWithoutThePrefixIsRefused() throws Exception {
        // altcha 3.2.2's verifySolution re-derives the key for the counter given and compares it with the
        // key given, without looking at the prefix: counter 0 and its key pass, with no search at all.
        AltchaVerifier verifier = verifier();
        JsonObject challenge = JsonParser.parseString(verifier.generateChallenge()).getAsJsonObject();
        long counter = 0;
        String key = derive(challenge.getAsJsonObject("parameters"), counter);
        while (key.startsWith(AltchaVerifier.KEY_PREFIX)) {
            key = derive(challenge.getAsJsonObject("parameters"), ++counter);
        }

        assertFalse(verifier.verify(payload(challenge, counter, key), null),
                "La clé exacte d'un compteur qui ne donne pas le préfixe ne prouve aucun travail");
    }

    @Test
    @DisplayName("A self-issued challenge is refused: solving alone proves nothing")
    void selfIssuedChallengeIsRefused() throws Exception {
        String parameters = "{\"algorithm\":\"PBKDF2/SHA-256\",\"cost\":1,\"expiresAt\":" + FAR_FUTURE
                + ",\"keyLength\":32,\"keyPrefix\":\"0\",\"nonce\":\"00112233445566778899aabbccddeeff\","
                + "\"salt\":\"ffeeddccbbaa99887766554433221100\"}";
        JsonObject forged = new JsonObject();
        forged.add("parameters", JsonParser.parseString(parameters));
        forged.addProperty("signature", "deadbeef");

        assertFalse(verifier().verify(solve(forged.toString()), null),
                "Un défi fabriqué par le client, jamais émis par ce serveur, doit être refusé");
    }

    @Test
    @DisplayName("A challenge issued under another secret is refused")
    void challengeFromAnotherSecretIsRefused() throws Exception {
        String token = solve(new AltchaVerifier("secret-of-realm-A", TEST_COST).generateChallenge());

        assertFalse(new AltchaVerifier("secret-of-realm-B", TEST_COST).verify(token, null),
                "Un défi signé avec un autre secret ne doit pas être accepté");
    }

    @Test
    @DisplayName("A key other than the one the counter derives is refused")
    void wrongDerivedKeyIsRefused() throws Exception {
        AltchaVerifier verifier = verifier();
        JsonObject solved = decode(solve(verifier.generateChallenge()));
        JsonObject solution = solved.getAsJsonObject("solution");
        String key = solution.get("derivedKey").getAsString();
        solution.addProperty("derivedKey", key.substring(0, key.length() - 1) + (key.endsWith("0") ? "1" : "0"));

        assertFalse(verifier.verify(encode(solved), null));
    }

    @Test
    @DisplayName("Parameters changed after solving are refused")
    void tamperedParametersAreRefused() throws Exception {
        AltchaVerifier verifier = verifier();
        JsonObject solved = decode(solve(verifier.generateChallenge()));
        solved.getAsJsonObject("challenge").getAsJsonObject("parameters").addProperty("cost", 1);

        assertFalse(verifier.verify(encode(solved), null), "La signature couvre chaque paramètre");
    }

    @Test
    @DisplayName("A solved challenge opens the gate once, not in every session it is replayed in")
    void solvedChallengeIsAcceptedOnce() throws Exception {
        AltchaVerifier verifier = verifier();
        String token = solve(verifier.generateChallenge());

        assertTrue(verifier.verify(token, null), "La première réponse doit être acceptée");
        assertFalse(verifier.verify(token, null), "La même réponse, rejouée, doit être refusée");
        assertFalse(new AltchaVerifier(SECRET, TEST_COST).verify(token, null),
                "…par une autre instance du vérificateur aussi : chaque requête en crée une");
    }

    @Test
    @DisplayName("An expired challenge is refused, even correctly solved")
    void expiredChallengeIsRefused() throws Exception {
        AltchaVerifier verifier = verifier();
        String token = solve(verifier.generateChallenge(Instant.now().minusSeconds(1)));

        assertFalse(verifier.verify(token, null), "Un défi expiré ne doit plus ouvrir la porte");
    }

    @Test
    @DisplayName("A genuinely signed challenge without an expiry is refused")
    void challengeWithoutExpiryIsRefused() throws Exception {
        String parameters = "{\"algorithm\":\"PBKDF2/SHA-256\",\"cost\":" + TEST_COST + ",\"keyLength\":32,"
                + "\"keyPrefix\":\"00\",\"nonce\":\"00112233445566778899aabbccddeeff\","
                + "\"salt\":\"ffeeddccbbaa99887766554433221100\"}";

        assertFalse(verifier().verify(solve(signed(parameters).toString()), null),
                "Rien ne mettrait jamais fin à un défi sans échéance");
    }

    @Test
    @DisplayName("An algorithm other than PBKDF2/SHA-256 is refused, even signed")
    void otherAlgorithmIsRefused() throws Exception {
        String parameters = "{\"algorithm\":\"SHA-256\",\"cost\":1,\"expiresAt\":" + FAR_FUTURE + ",\"keyLength\":32,"
                + "\"keyPrefix\":\"00\",\"nonce\":\"00112233445566778899aabbccddeeff\","
                + "\"salt\":\"ffeeddccbbaa99887766554433221100\"}";

        assertFalse(verifier().verify(payload(signed(parameters), 0, "00"), null));
    }

    @Test
    @DisplayName("A parameter this server never issues is refused, even signed")
    void extraParameterIsRefused() throws Exception {
        String parameters = "{\"algorithm\":\"PBKDF2/SHA-256\",\"cost\":" + TEST_COST + ",\"data\":{\"x\":\"y\"},"
                + "\"expiresAt\":" + FAR_FUTURE + ",\"keyLength\":32,\"keyPrefix\":\"00\","
                + "\"nonce\":\"00112233445566778899aabbccddeeff\",\"salt\":\"ffeeddccbbaa99887766554433221100\"}";

        assertFalse(verifier().verify(solve(signed(parameters).toString()), null));
    }

    @Test
    @DisplayName("Malformed, incomplete or version 1 tokens are refused without throwing")
    void malformedTokensAreRefused() {
        AltchaVerifier verifier = verifier();

        assertFalse(verifier.verify(null, null), "jeton null");
        assertFalse(verifier.verify("", null), "jeton vide");
        assertFalse(verifier.verify("not-valid-base64!!!", null), "base64 invalide");
        assertFalse(verifier.verify(base64("not json"), null), "JSON invalide");
        assertFalse(verifier.verify(base64("[1,2]"), null), "pas un objet");
        assertFalse(verifier.verify(base64("{}"), null), "champs manquants");
        assertFalse(verifier.verify(base64("{\"challenge\":{\"parameters\":\"x\"},\"solution\":{\"counter\":1.5}}"), null),
                "types inattendus");
        assertFalse(verifier.verify(base64("{\"algorithm\":\"SHA-256\",\"challenge\":\"abc\",\"number\":1,"
                + "\"salt\":\"x\",\"signature\":\"y\"}"), null), "réponse au format de la version 1");
    }

    @Test
    @DisplayName("A verifier with no secret configured accepts nothing")
    void missingSecretAcceptsNothing() throws Exception {
        String token = solve(verifier().generateChallenge());

        assertFalse(new AltchaVerifier(null, TEST_COST).verify(token, null), "secret null");
        assertFalse(new AltchaVerifier("", TEST_COST).verify(token, null), "secret vide");
    }

    // ===== Widget simulation =====

    /**
     * Searches counters from 0 as the widget's workers do, then encodes the answer the way the widget
     * submits it: base64 of {challenge: {parameters, signature}, solution: {counter, derivedKey, time}}.
     */
    private static String solve(String challengeJson) throws Exception {
        JsonObject challenge = JsonParser.parseString(challengeJson).getAsJsonObject();
        JsonObject parameters = challenge.getAsJsonObject("parameters");
        String prefix = parameters.get("keyPrefix").getAsString();
        for (long counter = 0; counter <= 0xFFFF_FFFFL; counter++) {
            String key = derive(parameters, counter);
            if (key.startsWith(prefix)) {
                return payload(challenge, counter, key);
            }
        }
        throw new AssertionError("Défi insoluble : le préfixe " + prefix + " n'apparaît pour aucun compteur");
    }

    private static String derive(JsonObject parameters, long counter) throws Exception {
        return HexFormat.of().formatHex(AltchaVerifier.pbkdf2Sha256(
                AltchaVerifier.password(parameters.get("nonce").getAsString(), counter),
                HexFormat.of().parseHex(parameters.get("salt").getAsString()),
                parameters.get("cost").getAsInt(), parameters.get("keyLength").getAsInt()));
    }

    private static String payload(JsonObject challenge, long counter, String derivedKey) {
        JsonObject signedChallenge = new JsonObject();
        signedChallenge.add("parameters", challenge.get("parameters"));
        signedChallenge.add("signature", challenge.get("signature"));
        JsonObject solution = new JsonObject();
        solution.addProperty("counter", counter);
        solution.addProperty("derivedKey", derivedKey);
        solution.addProperty("time", 12.5);
        JsonObject payload = new JsonObject();
        payload.add("challenge", signedChallenge);
        payload.add("solution", solution);
        return encode(payload);
    }

    /** A challenge for these parameters, signed with SECRET as this server would sign it. */
    private static JsonObject signed(String canonicalParameters) throws Exception {
        JsonObject challenge = new JsonObject();
        challenge.add("parameters", JsonParser.parseString(canonicalParameters));
        challenge.addProperty("signature", AltchaVerifier.hmacSha256Hex(canonicalParameters, SECRET));
        return challenge;
    }

    private static JsonObject parameters(String challengeJson) {
        return JsonParser.parseString(challengeJson).getAsJsonObject().getAsJsonObject("parameters");
    }

    private static String encode(JsonObject payload) {
        return base64(payload.toString());
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject decode(String token) {
        return JsonParser.parseString(new String(Base64.getDecoder().decode(token), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }
}
