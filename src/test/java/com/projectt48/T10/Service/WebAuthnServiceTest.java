package com.projectt48.T10.Service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Passkey ceremonies, up to the point where a real authenticator would be needed. The finish steps
 * can't be driven without a hardware/platform authenticator, so what's covered here is the half
 * this codebase actually owns: challenge generation and credential storage.
 * <p>
 * The challenge encoding matters more than it looks — the options JSON is hand-built with Gson
 * precisely because webauthn4j's own serializer emits standard Base64 where the WebAuthn spec
 * requires Base64URL, which browsers reject. A regression there would break every passkey login
 * with no server-side error to show for it.
 */
class WebAuthnServiceTest extends DatabaseTestBase {

    private static final Gson GSON = new Gson();
    private static final String REALM = "realm-webauthn";
    private static final String RP_ID = "app.example.com";

    private WebAuthnService service;
    private String idUser;

    @BeforeEach
    void setUp() {
        service = new WebAuthnService(dbManager);
        idUser = "user-" + UUID.randomUUID();
    }

    private static boolean isBase64Url(String value) {
        // Base64URL uses -/_ and no padding; standard Base64 uses +// and pads with '='.
        return value != null && !value.contains("+") && !value.contains("/") && !value.contains("=");
    }

    @Test
    @DisplayName("A registration challenge is issued in Base64URL as the spec requires")
    void registrationChallengeIsBase64Url() {
        WebAuthnRegistrationChallenge challenge =
                service.startRegistration(idUser, "alice", "Alice", RP_ID, "Mon Application", List.of());

        JsonObject options = GSON.fromJson(challenge.optionsJSON(), JsonObject.class);
        String encoded = options.get("challenge").getAsString();

        assertTrue(isBase64Url(encoded),
                "Le challenge doit être en Base64URL, sinon le navigateur rejette la cérémonie : " + encoded);
        assertTrue(challenge.challenge().length >= 16, "Le challenge doit être suffisamment long");
    }

    @Test
    @DisplayName("The registration options carry the relying party and the user")
    void registrationOptionsCarryRpAndUser() {
        WebAuthnRegistrationChallenge challenge =
                service.startRegistration(idUser, "alice", "Alice", RP_ID, "Mon Application", List.of());

        JsonObject options = GSON.fromJson(challenge.optionsJSON(), JsonObject.class);

        assertEquals(RP_ID, options.getAsJsonObject("rp").get("id").getAsString());
        assertEquals("Mon Application", options.getAsJsonObject("rp").get("name").getAsString());
        assertEquals("alice", options.getAsJsonObject("user").get("name").getAsString());
        assertEquals("Alice", options.getAsJsonObject("user").get("displayName").getAsString());
    }

    @Test
    @DisplayName("Two challenges are never the same")
    void challengesAreUnique() {
        // A reused challenge would make a captured assertion replayable.
        byte[] first = service.startRegistration(idUser, "alice", "Alice", RP_ID, "App", List.of()).challenge();
        byte[] second = service.startRegistration(idUser, "alice", "Alice", RP_ID, "App", List.of()).challenge();

        assertNotEquals(java.util.Arrays.toString(first), java.util.Arrays.toString(second));
    }

    @Test
    @DisplayName("An authentication challenge is issued in Base64URL too")
    void authenticationChallengeIsBase64Url() {
        WebAuthnAuthenticationChallenge challenge = service.startAuthentication(RP_ID, List.of());

        JsonObject options = GSON.fromJson(challenge.optionsJSON(), JsonObject.class);

        assertTrue(isBase64Url(options.get("challenge").getAsString()));
        assertEquals(RP_ID, options.get("rpId").getAsString());
    }

    @Test
    @DisplayName("An empty credential list means discoverable-credential login")
    void emptyAllowListEnablesDiscoverableLogin() {
        // Login without typing an identifier first: the browser offers whatever passkey it holds
        // for this domain, which only works if allowCredentials is left empty.
        JsonObject options = GSON.fromJson(
                service.startAuthentication(RP_ID, List.of()).optionsJSON(), JsonObject.class);

        assertTrue(options.getAsJsonArray("allowCredentials").isEmpty(),
                "Une liste vide doit être transmise telle quelle pour la connexion sans identifiant");
    }

    @Test
    @DisplayName("A user with no passkey has an empty credential list")
    void noCredentialsByDefault() {
        assertTrue(service.listCredentials(REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("A malformed registration response is rejected rather than throwing")
    void malformedRegistrationResponseIsRejected() {
        // The response comes straight from the browser, so it is untrusted input: it must fail the
        // ceremony, never surface a parse exception to the login flow.
        assertFalse(service.finishRegistration(idUser, REALM, "Ma clé", "https://" + RP_ID, RP_ID,
                new byte[32], "ceci n'est pas du JSON"));
    }

    @Test
    @DisplayName("A malformed authentication response is rejected rather than throwing")
    void malformedAuthenticationResponseIsRejected() {
        assertTrue(service.finishAuthentication(REALM, "https://" + RP_ID, RP_ID,
                new byte[32], "ceci n'est pas du JSON").isEmpty());
    }

    @Test
    @DisplayName("Deleting credentials for a user without any is harmless")
    void deletingAbsentCredentialsIsHarmless() {
        service.deleteAllCredentials(REALM, idUser);
        service.deleteCredential(REALM, idUser, "credential-inexistant");
    }
}
