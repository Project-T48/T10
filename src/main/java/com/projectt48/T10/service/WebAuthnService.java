package com.projectt48.T10.service;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.projectt48.T10.internal.RgpdPasskey;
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
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.WebAuthnCredentialDataBase;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.StoredPasskey;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;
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
 * Server-side WebAuthn (Passkeys / FIDO2) ceremonies, via webauthn4j-core. The person is verified by
 * their device each time — a PIN, a finger, a face — and the answer refused otherwise: a passkey replaces
 * the password and the second factor both, and a key found on a desk is only one of them.
 */
public class WebAuthnService {

    private static final long CEREMONY_TIMEOUT_MS = 60_000L;

    private final WebAuthnCredentialDataBase credentialRepository;
    private final WebAuthnManager webAuthnManager = WebAuthnManager.createNonStrictWebAuthnManager();
    private final ObjectConverter objectConverter = new ObjectConverter();
    private final AttestedCredentialDataConverter attestedCredentialDataConverter =
            new AttestedCredentialDataConverter(objectConverter);
    private final Gson gson = new Gson();

    public WebAuthnService(DbManager dbManager) {
        this.credentialRepository = new WebAuthnCredentialDataBase(dbManager);
    }

    /** The WebAuthn user handle of this account on this realm: SHA-256 of {@code realm:idUser}. */
    static byte[] userHandle(String idRealm, String idUser) {
        try {
            return MessageDigest.getInstance("SHA-256").digest((idRealm + ":" + idUser).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("[T10] SHA-256 unavailable", e);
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
        // so the browser can only offer a passkey that carries its account itself.
        authenticatorSelection.addProperty("residentKey", "required");
        authenticatorSelection.addProperty("requireResidentKey", true);
        authenticatorSelection.addProperty("userVerification", "required");
        options.add("authenticatorSelection", authenticatorSelection);
        options.addProperty("attestation", "none");

        return new WebAuthnRegistrationChallenge(gson.toJson(options), challengeBytes);
    }

    private static ServerProperty serverProperty(String origin, String rpId, byte[] expectedChallenge) {
        return ServerProperty.builder()
                .origin(Origin.create(origin))
                .rpId(rpId)
                .challenge(new DefaultChallenge(expectedChallenge))
                .build();
    }

    /** Verifies the registration response and persists the new credential. */
    public boolean finishRegistration(String idUser, String idRealm, String label, String origin, String rpId,
                                       byte[] expectedChallenge, String registrationResponseJSON) {
        return finishRegistration(idUser, idRealm, label, origin, rpId, expectedChallenge, registrationResponseJSON,
                () -> { });
    }

    /**
     * The same.
     *
     * @param beforeSaving run once the response is found good and before anything is written: a proof is
     * spent there, never on a response that fails. What it throws stops the registration
     */
    public boolean finishRegistration(String idUser, String idRealm, String label, String origin, String rpId,
                                       byte[] expectedChallenge, String registrationResponseJSON,
                                       Runnable beforeSaving) {
        RegistrationData registrationData;
        try {
            registrationData = webAuthnManager.parseRegistrationResponseJSON(registrationResponseJSON);
        } catch (RuntimeException e) {
            // RuntimeException, not just webauthn4j's own DataConversionException (a subclass of
            // it): this JSON comes straight from the browser, so it is untrusted input, and
            // webauthn4j lets a raw Jackson parse failure escape for malformed content instead of
            // wrapping it.
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] WebAuthn registration response unreadable: " + e);
            return false;
        }

        ServerProperty serverProperty = serverProperty(origin, rpId, expectedChallenge);
        RegistrationParameters registrationParameters = new RegistrationParameters(serverProperty, null, true, true);

        try {
            webAuthnManager.verify(registrationData, registrationParameters);
        } catch (VerificationException e) {
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] WebAuthn registration verification failed for idUser: " + idUser + ": " + e);
            return false;
        }

        CredentialRecord credentialRecord = new CredentialRecordImpl(
                registrationData.getAttestationObject(),
                registrationData.getCollectedClientData(),
                registrationData.getClientExtensions(),
                registrationData.getTransports());

        beforeSaving.run();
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
        options.addProperty("userVerification", "required");

        return new WebAuthnAuthenticationChallenge(gson.toJson(options), challengeBytes);
    }

    /** Verifies the assertion and returns the matching idUser if the signature is valid. */
    public Optional<String> finishAuthentication(String idRealm, String origin, String rpId,
                                                   byte[] expectedChallenge, String authenticationResponseJSON) {
        AuthenticationData authenticationData;
        try {
            authenticationData = webAuthnManager.parseAuthenticationResponseJSON(authenticationResponseJSON);
        } catch (RuntimeException e) {
            // See finishRegistration: untrusted browser input must fail the ceremony, never surface
            // a parse exception to the login flow.
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] WebAuthn authentication response unreadable: " + e);
            return Optional.empty();
        }

        String credentialIdBase64 = Base64.getEncoder().encodeToString(authenticationData.getCredentialId());
        WebAuthnCredentialDataBase.StoredCredential stored = credentialRepository.findByCredentialId(idRealm, credentialIdBase64).orElse(null);
        if (stored == null) {
            return Optional.empty();
        }
        if (stored.isRevoked()) {
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] Revoked passkey presented on " + idRealm + ": " + credentialIdBase64 + ".");
            return Optional.empty();
        }

        Optional<CredentialRecord> readable = fromStorageJson(stored.credentialJson());
        if (readable.isEmpty()) {
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] Unreadable passkey for credential " + credentialIdBase64
                    + ": registered by an earlier version of T10, it must be deleted and then added again.");
            return Optional.empty();
        }
        CredentialRecord credentialRecord = readable.get();

        ServerProperty serverProperty = serverProperty(origin, rpId, expectedChallenge);
        AuthenticationParameters authenticationParameters = new AuthenticationParameters(
                serverProperty, credentialRecord, null, true, true);

        try {
            webAuthnManager.verify(authenticationData, authenticationParameters);
        } catch (VerificationException e) {
            LogAPI.warnFor("T10", "WebAuthnService", "[T10] WebAuthn authentication verification failed for credential: " + credentialIdBase64 + ": " + e);
            return Optional.empty();
        }

        credentialRecord.setCounter(authenticationData.getAuthenticatorData().getSignCount());
        credentialRepository.updateCredentialJson(idRealm, credentialIdBase64, toStorageJson(credentialRecord));

        return Optional.of(stored.idUser());
    }

    public List<WebAuthnCredentialDataBase.StoredCredential> listCredentials(String idRealm, String idUser) {
        return credentialRepository.findByUser(idRealm, idUser);
    }

    public List<RgpdPasskey> listForExport(String idRealm, String idUser) {
        return credentialRepository.listForExport(idRealm, idUser);
    }

    /** Whether any account on this realm has registered a passkey. */
    public boolean hasCredentials(String idRealm) {
        return credentialRepository.existsForRealm(idRealm);
    }

    /** Stops trusting a passkey from now on; the authenticator keeps its key, T10 refuses it. */
    public void revokeCredential(String idRealm, String idUser, String credentialIdBase64) {
        credentialRepository.revoke(idRealm, idUser, credentialIdBase64, System.currentTimeMillis());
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
     * login needs, as a StoredPasskey written through GlobalModel like the rest of T10's stored
     * models.
     */
    private String toStorageJson(CredentialRecord record) {
        StoredPasskey stored = new StoredPasskey(
                Base64.getEncoder().encodeToString(attestedCredentialDataConverter.convert(record.getAttestedCredentialData())),
                record.getCounter(),
                Boolean.TRUE.equals(record.isUvInitialized()),
                Boolean.TRUE.equals(record.isBackupEligible()),
                Boolean.TRUE.equals(record.isBackedUp()));
        return GlobalModel.exportModel(ParameterExport.builder(stored)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /**
     * The stored record, or empty for a row this version cannot read — one written the former
     * Jackson way.
     */
    private Optional<CredentialRecord> fromStorageJson(String json) {
        try {
            StoredPasskey stored = GlobalModel.importData(ParameterImport.builder(json, StoredPasskey.class).build());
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
