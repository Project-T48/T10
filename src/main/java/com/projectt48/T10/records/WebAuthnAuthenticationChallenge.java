package com.projectt48.T10.records;

/**
 * Credential request options to send as-is to the browser, plus the raw challenge to keep in
 * session until the authentication is finished.
 */
public record WebAuthnAuthenticationChallenge(String optionsJSON, byte[] challenge) {
}
