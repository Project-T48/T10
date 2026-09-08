package com.projectt48.T10.records;

/**
 * Credential request options to send as-is to the browser, plus the raw challenge to keep in
 * session until the authentication is finished.
 * <p>
 * Lives here rather than nested in WebAuthnService because
 * {@link com.projectt48.T10.api.Passkeys#startPasskeyLogin} returns it: a type appearing in a
 * public signature has to sit in an exported package, or a host on the module path cannot even
 * name what it receives.
 * <p>
 * Distinct from {@link WebAuthnRegistrationChallenge} despite the identical shape — see there.
 */
public record WebAuthnAuthenticationChallenge(String optionsJSON, byte[] challenge) {
}
