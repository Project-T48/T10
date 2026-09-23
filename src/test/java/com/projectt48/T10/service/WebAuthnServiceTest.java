package com.projectt48.T10.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.db.WebAuthnCredentialDataBase;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.attestation.authenticator.AAGUID;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Passkey ceremonies. */
@Tag("authentication")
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
        // Base64URL uses -/_ and no padding
        return value != null && !value.contains("+") && !value.contains("/") && !value.contains("=");
    }

    @Test
    @DisplayName("A registration challenge is issued in Base64URL as the spec requires")
    void registrationChallengeIsBase64Url() {
        WebAuthnRegistrationChallenge challenge =
                service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "Mon Application", List.of());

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
                service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "Mon Application", List.of());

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
        byte[] first = service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "App", List.of()).challenge();
        byte[] second = service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "App", List.of()).challenge();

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
    @DisplayName("Revoking or erasing credentials for a user without any is harmless")
    void revokingAbsentCredentialsIsHarmless() {
        service.deleteAllCredentials(REALM, idUser);
        service.revokeCredential(REALM, idUser, "credential-inexistant");
    }

    @Test
    @DisplayName("A revoked passkey no longer logs in, though the device still holds its key")
    void aRevokedPasskeyIsRefused() throws GeneralSecurityException {
        SoftwarePasskey passkey = register();
        assertEquals(Optional.of(idUser), logIn(passkey, passkey.keys(), 1));

        service.revokeCredential(REALM, idUser,
                java.util.Base64.getEncoder().encodeToString(passkey.credentialId()));

        // The same device, the same key, a valid signature: refused all the same.
        assertEquals(Optional.empty(), logIn(passkey, passkey.keys(), 2));
        assertTrue(service.listCredentials(REALM, idUser).isEmpty(), "Une passkey révoquée n'est plus proposée");
    }

    @Test
    @DisplayName("Registration asks for a discoverable passkey, since the login names no account")
    void registrationAsksForADiscoverablePasskey() {
        JsonObject selection = GSON.fromJson(
                service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "App", List.of()).optionsJSON(),
                JsonObject.class).getAsJsonObject("authenticatorSelection");

        assertEquals("required", selection.get("residentKey").getAsString());
        assertTrue(selection.get("requireResidentKey").getAsBoolean());
    }

    // ===== Whole ceremonies, against a software authenticator =====

    private static final String ORIGIN = "https://" + RP_ID;
    /** User present, user verified. */
    private static final byte FLAGS_UP_UV = 0x05;
    /** User present, user verified, attested credential data included. */
    private static final byte FLAGS_UP_UV_AT = 0x45;

    /** What an authenticator keeps for one passkey: its key pair and its credential id. */
    private record SoftwarePasskey(KeyPair keys, byte[] credentialId) {

        static SoftwarePasskey create() throws GeneralSecurityException {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            byte[] credentialId = new byte[32];
            new SecureRandom().nextBytes(credentialId);
            return new SoftwarePasskey(generator.generateKeyPair(), credentialId);
        }
    }

    private static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static byte[] sha256(byte[] data) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static byte[] clientData(String type, byte[] challenge) {
        JsonObject clientData = new JsonObject();
        clientData.addProperty("type", type);
        clientData.addProperty("challenge", base64Url(challenge));
        clientData.addProperty("origin", ORIGIN);
        clientData.addProperty("crossOrigin", false);
        return GSON.toJson(clientData).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] authenticatorData(byte flags, int signCount, byte[] attestedCredentialData)
            throws GeneralSecurityException {
        ByteBuffer buffer = ByteBuffer.allocate(37 + attestedCredentialData.length);
        buffer.put(sha256(RP_ID.getBytes(StandardCharsets.UTF_8)));
        buffer.put(flags);
        buffer.putInt(signCount);
        buffer.put(attestedCredentialData);
        return buffer.array();
    }

    /** What navigator.credentials.create() hands back, as WebAuthnBridge serialises it. */
    private static String registrationResponse(SoftwarePasskey passkey, byte[] challenge) throws GeneralSecurityException {
        ObjectConverter converter = new ObjectConverter();
        AttestedCredentialData attested = new AttestedCredentialData(AAGUID.ZERO, passkey.credentialId(),
                EC2COSEKey.create((ECPublicKey) passkey.keys().getPublic(), COSEAlgorithmIdentifier.ES256));
        byte[] authData = authenticatorData(FLAGS_UP_UV_AT, 0,
                new AttestedCredentialDataConverter(converter).convert(attested));

        Map<String, Object> attestationObject = new LinkedHashMap<>();
        attestationObject.put("fmt", "none");
        attestationObject.put("attStmt", Map.of());
        attestationObject.put("authData", authData);

        JsonObject response = new JsonObject();
        response.addProperty("clientDataJSON", base64Url(clientData("webauthn.create", challenge)));
        response.addProperty("attestationObject",
                base64Url(converter.getCborConverter().writeValueAsBytes(attestationObject)));
        return credential(passkey, response);
    }

    /** What navigator.credentials.get() hands back, signed with {@code signingKeys}. */
    private static String authenticationResponse(SoftwarePasskey passkey, KeyPair signingKeys, byte[] challenge,
                                                 String userHandle, int signCount) throws GeneralSecurityException {
        byte[] clientDataJson = clientData("webauthn.get", challenge);
        byte[] authData = authenticatorData(FLAGS_UP_UV, signCount, new byte[0]);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(signingKeys.getPrivate());
        signer.update(authData);
        signer.update(sha256(clientDataJson));

        JsonObject response = new JsonObject();
        response.addProperty("clientDataJSON", base64Url(clientDataJson));
        response.addProperty("authenticatorData", base64Url(authData));
        response.addProperty("signature", base64Url(signer.sign()));
        response.addProperty("userHandle", base64Url(userHandle.getBytes(StandardCharsets.UTF_8)));
        return credential(passkey, response);
    }

    private static String credential(SoftwarePasskey passkey, JsonObject response) {
        JsonObject credential = new JsonObject();
        credential.addProperty("id", base64Url(passkey.credentialId()));
        credential.addProperty("rawId", base64Url(passkey.credentialId()));
        credential.addProperty("type", "public-key");
        credential.add("response", response);
        credential.add("clientExtensionResults", new JsonObject());
        return GSON.toJson(credential);
    }

    private SoftwarePasskey register() throws GeneralSecurityException {
        SoftwarePasskey passkey = SoftwarePasskey.create();
        WebAuthnRegistrationChallenge registration =
                service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "App", List.of());
        assertTrue(service.finishRegistration(idUser, REALM, "Ma clé", ORIGIN, RP_ID,
                        registration.challenge(), registrationResponse(passkey, registration.challenge())),
                "L'enregistrement d'une passkey valide doit aboutir");
        return passkey;
    }

    private Optional<String> logIn(SoftwarePasskey passkey, KeyPair signingKeys, int signCount)
            throws GeneralSecurityException {
        WebAuthnAuthenticationChallenge login = service.startAuthentication(RP_ID, List.of());
        return service.finishAuthentication(REALM, ORIGIN, RP_ID, login.challenge(),
                authenticationResponse(passkey, signingKeys, login.challenge(), idUser, signCount));
    }

    @Test
    @DisplayName("A realm has passkeys only once one is registered on it")
    void realmHasPasskeysOnlyOnceOneIsRegistered() throws GeneralSecurityException {
        // What decides whether the login page offers passkey login at all.
        String realm = "realm-webauthn-" + UUID.randomUUID();
        assertFalse(service.hasCredentials(realm));

        SoftwarePasskey passkey = SoftwarePasskey.create();
        WebAuthnRegistrationChallenge registration =
                service.startRegistration(REALM, idUser,"alice", "Alice", RP_ID, "App", List.of());
        assertTrue(service.finishRegistration(idUser, realm, "Ma clé", ORIGIN, RP_ID,
                registration.challenge(), registrationResponse(passkey, registration.challenge())));

        assertTrue(service.hasCredentials(realm));
        assertFalse(service.hasCredentials("realm-webauthn-" + UUID.randomUUID()));
    }

    @Test
    @DisplayName("A registered passkey logs its owner in, and again at its next use")
    void registeredPasskeyLogsIn() throws GeneralSecurityException {
        SoftwarePasskey passkey = register();
        assertEquals(1, service.listCredentials(REALM, idUser).size());

        // Twice: the second login reads back what the first one wrote (the updated counter).
        assertEquals(Optional.of(idUser), logIn(passkey, passkey.keys(), 1));
        assertEquals(Optional.of(idUser), logIn(passkey, passkey.keys(), 2));
    }

    @Test
    @DisplayName("A passkey stored in the former, unreadable form is refused rather than throwing")
    void formerlyStoredPasskeyIsRefused() throws GeneralSecurityException {
        // Reading it back threw, and the exception reached the login screen.
        SoftwarePasskey passkey = SoftwarePasskey.create();
        new WebAuthnCredentialDataBase(dbManager).save(idUser, REALM,
                Base64.getEncoder().encodeToString(passkey.credentialId()), "ancienne",
                "{\"attestedCredentialData\":{\"aaguid\":\"00000000-0000-0000-0000-000000000000\"},\"counter\":0}");

        assertTrue(logIn(passkey, passkey.keys(), 1).isEmpty());
    }

    @Test
    @DisplayName("An assertion signed with another key is refused")
    void foreignSignatureIsRefused() throws GeneralSecurityException {
        SoftwarePasskey passkey = register();
        KeyPair impostor = SoftwarePasskey.create().keys();

        assertTrue(logIn(passkey, impostor, 1).isEmpty(),
                "Une signature qui ne vient pas de la clé enregistrée doit être refusée");
    }

    @Test
    @DisplayName("The user handle is scoped to the realm, and does not carry the account id")
    void userHandleIsScopedToTheRealm() {
        // An authenticator keeps one discoverable passkey per relying party and user handle, and
        // every realm shares the host name: with the account id as handle, a second realm's passkey
        // replaced the first one's on the device.
        String onFirstRealm = GSON.fromJson(service.startRegistration(REALM, idUser, "alice", "Alice", RP_ID, "App", List.of())
                .optionsJSON(), JsonObject.class).getAsJsonObject("user").get("id").getAsString();
        String onSecondRealm = GSON.fromJson(service.startRegistration("autre-" + REALM, idUser, "alice", "Alice", RP_ID, "App", List.of())
                .optionsJSON(), JsonObject.class).getAsJsonObject("user").get("id").getAsString();

        assertNotEquals(onFirstRealm, onSecondRealm, "Deux realms, deux passkeys distinctes sur le même appareil");
        assertNotEquals(base64Url(idUser.getBytes(StandardCharsets.UTF_8)), onFirstRealm,
                "L'identifiant de l'identité ne doit pas être remis au navigateur");
    }
}
