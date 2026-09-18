package com.projectt48.T10.Service;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecord;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.WebAuthnCredentialDataBase;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.StoredPasskey;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.verifier.exception.VerificationException;
import com.projectt48.logFacility.LogAPI;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Server-side WebAuthn (Passkeys / FIDO2) ceremonies, via webauthn4j-core. Mirrors the api façade's
 * login()/verifyOtp() split: a start step (generates a challenge for the browser) and a
 * finish step (verifies the authenticator's signed response).
 * <p>
 * origin and rpId are supplied by the caller, never guessed here — only the web host knows
 * its real browser-facing origin; a mismatch silently fails WebAuthn verification.
 * <p>
 * The challenge is NOT persisted here — the caller (Passkeys) must keep it in session between
 * the start and finish steps, same pattern as SecurityContext#setAwaiting2Fa for OTP.
 * <p>
 * IMPORTANT: the creation/request options sent to the browser (startRegistration/
 * startAuthentication) are built by hand in JSON (Gson), not via webauthn4j's ObjectConverter,
 * because it Base64-STANDARD-encodes byte[] fields while the WebAuthn spec requires Base64URL
 * (see webauthn4j/webauthn4j#692). The reverse direction (parseRegistrationResponseJSON /
 * parseAuthenticationResponseJSON) is a documented first-class library feature and needs no
 * manual construction.
 */
public class WebAuthnService {

    private static final long CEREMONY_TIMEOUT_MS = 60_000L;

    private final WebAuthnCredentialDataBase credentialRepository;
    private final WebAuthnManager webAuthnManager = WebAuthnManager.createNonStrictWebAuthnManager();
    private final ObjectConverter objectConverter = new ObjectConverter();
    private final AttestedCredentialDataConverter attestedCredentialDataConverter =
            new AttestedCredentialDataConverter(objectConverter);
    private final Gson gson = new Gson();

    public WebAuthnService(AccountDbManager dbManager) {
        this.credentialRepository = new WebAuthnCredentialDataBase(dbManager);
    }

    /**
     * The WebAuthn user handle of this account on this realm: SHA-256 of {@code realm:idUser}.
     * <p>
     * Not the idUser. An authenticator keeps ONE discoverable passkey per relying party and user
     * handle, and the relying party is the host name — the same for every realm of the application.
     * With the global idUser as handle, a passkey registered on a second realm replaced the first
     * realm's on the device, without a word. The handle is also given to any page that asks the
     * browser for a passkey: a digest scoped to the realm says nothing of the identity behind it.
     * <p>
     * Nothing reads it back: a login finds its account by credential id (finishAuthentication), so
     * passkeys registered under the former handle keep working.
     */
    static byte[] userHandle(String idRealm, String idUser) {
        try {
            return MessageDigest.getInstance("SHA-256").digest((idRealm + ":" + idUser).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("[T10] SHA-256 indisponible", e);
        }
    }

    public WebAuthnRegistrationChallenge startRegistration(String idRealm, String idUser, String username, String displayName,
                                                     String rpId, String rpName, List<byte[]> excludeCredentialIds) {
        byte[] challengeBytes = randomChallengeBytes();

        JsonObject rp = new JsonObject();
        rp.addProperty("id", rpId);
        rp.addProperty("name", rpName);

        JsonObject user = new JsonObject();
        user.addProperty("id", base64Url(userHandle(idRealm, idUser)));
        user.addProperty("name", username);
        user.addProperty("displayName", displayName);

        JsonArray pubKeyCredParams = new JsonArray();
        pubKeyCredParams.add(pubKeyCredParam(-7));   // ES256
        pubKeyCredParams.add(pubKeyCredParam(-257)); // RS256

        JsonObject options = new JsonObject();
        options.add("rp", rp);
        options.add("user", user);
        options.addProperty("challenge", base64Url(challengeBytes));
        options.add("pubKeyCredParams", pubKeyCredParams);
        options.addProperty("timeout", CEREMONY_TIMEOUT_MS);
        options.add("excludeCredentials", credentialDescriptorArray(excludeCredentialIds));

        JsonObject authenticatorSelection = new JsonObject();
        // Discoverable: the login names no account (startAuthentication sends no allowCredentials),
        // so the browser can only offer a passkey that carries its account itself. Not asked for, a
        // security key creates a non-discoverable one, and the login then has nothing to offer.
        authenticatorSelection.addProperty("residentKey", "required");
        authenticatorSelection.addProperty("requireResidentKey", true);
        authenticatorSelection.addProperty("userVerification", "preferred");
        options.add("authenticatorSelection", authenticatorSelection);
        options.addProperty("attestation", "none");

        return new WebAuthnRegistrationChallenge(gson.toJson(options), challengeBytes);
    }

    /**
     * Verifies the registration response and persists the new credential. expectedChallenge
     * MUST be the one returned by startRegistration() for this same attempt, or webauthn4j
     * verification fails by construction (the signed challenge won't match).
     */
    public boolean finishRegistration(String idUser, String idRealm, String label, String origin, String rpId,
                                       byte[] expectedChallenge, String registrationResponseJSON) {
        RegistrationData registrationData;
        try {
            registrationData = webAuthnManager.parseRegistrationResponseJSON(registrationResponseJSON);
        } catch (RuntimeException e) {
            // RuntimeException, not just webauthn4j's own DataConversionException (a subclass of
            // it): this JSON comes straight from the browser, so it is untrusted input, and
            // webauthn4j lets a raw Jackson parse failure escape for malformed content instead of
            // wrapping it. Catching the narrower type let that propagate out of the ceremony
            // rather than simply failing it — the same class of bug as AltchaVerifier's JSON
            // handling.
            LogAPI.warn("WebAuthnService", "[T10] Réponse d'enregistrement WebAuthn illisible : " + e);
            return false;
        }

        ServerProperty serverProperty = new ServerProperty(Origin.create(origin), rpId, new DefaultChallenge(expectedChallenge));
        RegistrationParameters registrationParameters = new RegistrationParameters(serverProperty, null, false, true);

        try {
            webAuthnManager.verify(registrationData, registrationParameters);
        } catch (VerificationException e) {
            LogAPI.warn("WebAuthnService", "[T10] Échec de vérification d'enregistrement WebAuthn pour l'idUser : " + idUser + " : " + e);
            return false;
        }

        CredentialRecord credentialRecord = new CredentialRecordImpl(
                registrationData.getAttestationObject(),
                registrationData.getCollectedClientData(),
                registrationData.getClientExtensions(),
                registrationData.getTransports());

        String credentialIdBase64 = Base64.getEncoder().encodeToString(
                credentialRecord.getAttestedCredentialData().getCredentialId());
        credentialRepository.save(idUser, idRealm, credentialIdBase64, label, toStorageJson(credentialRecord));
        return true;
    }

    /**
     * Empty/null allowCredentialIds lets the browser offer any passkey known for this rpId
     * (discoverable credential flow / login without a prior identifier).
     */
    public WebAuthnAuthenticationChallenge startAuthentication(String rpId, List<byte[]> allowCredentialIds) {
        byte[] challengeBytes = randomChallengeBytes();

        JsonObject options = new JsonObject();
        options.addProperty("challenge", base64Url(challengeBytes));
        options.addProperty("timeout", CEREMONY_TIMEOUT_MS);
        options.addProperty("rpId", rpId);
        options.add("allowCredentials", credentialDescriptorArray(allowCredentialIds));
        options.addProperty("userVerification", "preferred");

        return new WebAuthnAuthenticationChallenge(gson.toJson(options), challengeBytes);
    }

    /**
     * Verifies the assertion and returns the matching idUser if the signature is valid.
     * Updates the persisted signature counter (anti-cloning: a regressing/stagnant counter is
     * already detected by webAuthnManager.verify() itself).
     */
    public Optional<String> finishAuthentication(String idRealm, String origin, String rpId,
                                                   byte[] expectedChallenge, String authenticationResponseJSON) {
        AuthenticationData authenticationData;
        try {
            authenticationData = webAuthnManager.parseAuthenticationResponseJSON(authenticationResponseJSON);
        } catch (RuntimeException e) {
            // See finishRegistration: untrusted browser input must fail the ceremony, never
            // surface a parse exception to the login flow.
            LogAPI.warn("WebAuthnService", "[T10] Réponse d'authentification WebAuthn illisible : " + e);
            return Optional.empty();
        }

        String credentialIdBase64 = Base64.getEncoder().encodeToString(authenticationData.getCredentialId());
        WebAuthnCredentialDataBase.StoredCredential stored = credentialRepository.findByCredentialId(idRealm, credentialIdBase64).orElse(null);
        if (stored == null) {
            return Optional.empty();
        }

        Optional<CredentialRecord> readable = fromStorageJson(stored.credentialJson());
        if (readable.isEmpty()) {
            LogAPI.warn("WebAuthnService", "[T10] Passkey illisible pour le credential " + credentialIdBase64
                    + " : enregistrée par une version antérieure de T10, elle doit être supprimée puis ajoutée à nouveau.");
            return Optional.empty();
        }
        CredentialRecord credentialRecord = readable.get();

        ServerProperty serverProperty = new ServerProperty(Origin.create(origin), rpId, new DefaultChallenge(expectedChallenge));
        AuthenticationParameters authenticationParameters = new AuthenticationParameters(
                serverProperty, credentialRecord, null, false, true);

        try {
            webAuthnManager.verify(authenticationData, authenticationParameters);
        } catch (VerificationException e) {
            LogAPI.warn("WebAuthnService", "[T10] Échec de vérification d'authentification WebAuthn pour le credential : " + credentialIdBase64 + " : " + e);
            return Optional.empty();
        }

        credentialRecord.setCounter(authenticationData.getAuthenticatorData().getSignCount());
        credentialRepository.updateCredentialJson(idRealm, credentialIdBase64, toStorageJson(credentialRecord));

        return Optional.of(stored.idUser());
    }

    public List<WebAuthnCredentialDataBase.StoredCredential> listCredentials(String idRealm, String idUser) {
        return credentialRepository.findByUser(idRealm, idUser);
    }

    /** Whether any account on this realm has registered a passkey. */
    public boolean hasCredentials(String idRealm) {
        return credentialRepository.existsForRealm(idRealm);
    }

    public void deleteCredential(String idRealm, String idUser, String credentialIdBase64) {
        credentialRepository.delete(idRealm, idUser, credentialIdBase64);
    }

    public void deleteAllCredentials(String idRealm, String idUser) {
        credentialRepository.deleteAllByUser(idRealm, idUser);
    }

    private JsonArray credentialDescriptorArray(List<byte[]> credentialIds) {
        JsonArray array = new JsonArray();
        if (credentialIds != null) {
            for (byte[] id : credentialIds) {
                array.add(pubKeyCredentialDescriptor(id));
            }
        }
        return array;
    }

    private JsonObject pubKeyCredentialDescriptor(byte[] credentialId) {
        JsonObject descriptor = new JsonObject();
        descriptor.addProperty("type", "public-key");
        descriptor.addProperty("id", base64Url(credentialId));
        return descriptor;
    }

    private JsonObject pubKeyCredParam(int coseAlgorithm) {
        JsonObject param = new JsonObject();
        param.addProperty("type", "public-key");
        param.addProperty("alg", coseAlgorithm);
        return param;
    }

    private static byte[] randomChallengeBytes() {
        return new DefaultChallenge().getValue();
    }

    private static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    /**
     * CredentialRecord for DB storage only (never sent to the browser — see class javadoc): what a
     * login needs, as a StoredPasskey written through ModelUnify like the rest of T10's stored models.
     * The attested credential data (credential id and public key) goes in webauthn4j's own binary form
     * (AttestedCredentialDataConverter), next to the signature counter and the user-verification and
     * backup flags.
     * <p>
     * The record used to go through Jackson whole. Jackson writes CredentialRecordImpl but cannot read
     * it back — the class has no creator — so every passkey registered fine and none could ever log
     * in. Rows written that way are unreadable (fromStorageJson) and have to be registered again.
     */
    private String toStorageJson(CredentialRecord record) {
        StoredPasskey stored = new StoredPasskey(
                Base64.getEncoder().encodeToString(attestedCredentialDataConverter.convert(record.getAttestedCredentialData())),
                record.getCounter(),
                Boolean.TRUE.equals(record.isUvInitialized()),
                Boolean.TRUE.equals(record.isBackupEligible()),
                Boolean.TRUE.equals(record.isBackedUp()));
        return ModelUnify.exportModel(ParameterExport.builder(stored)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /** The stored record, or empty for a row this version cannot read — one written the former Jackson way. */
    private Optional<CredentialRecord> fromStorageJson(String json) {
        try {
            StoredPasskey stored = ModelUnify.importData(ParameterImport.builder(json, StoredPasskey.class).build());
            if (stored == null || stored.attestedCredentialData() == null) {
                return Optional.empty();
            }
            AttestedCredentialData attestedCredentialData =
                    attestedCredentialDataConverter.convert(Base64.getDecoder().decode(stored.attestedCredentialData()));
            return Optional.of(new CredentialRecordImpl(new NoneAttestationStatement(),
                    stored.uvInitialized(), stored.backupEligible(), stored.backedUp(), stored.counter(),
                    attestedCredentialData, null, null, null, null));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }
}
