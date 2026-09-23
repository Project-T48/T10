package com.projectt48.T10.records;

/**
 * Credential creation options to send as-is to the browser (JSON for
 * {@code PublicKeyCredential.parseCreationOptionsFromJSON()}), plus the raw challenge to keep in
 * session until the registration is finished.
 */
public record WebAuthnRegistrationChallenge(String optionsJSON, byte[] challenge) {
}
