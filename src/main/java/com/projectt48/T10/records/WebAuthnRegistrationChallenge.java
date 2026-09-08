package com.projectt48.T10.records;

/**
 * Credential creation options to send as-is to the browser (JSON for
 * {@code PublicKeyCredential.parseCreationOptionsFromJSON()}), plus the raw challenge to keep in
 * session until the registration is finished.
 * <p>
 * Lives here rather than nested in WebAuthnService because
 * {@link com.projectt48.T10.api.Passkeys#startPasskeyRegistration} returns it: a type appearing in
 * a public signature has to sit in an exported package, or a host on the module path cannot even
 * name what it receives.
 * <p>
 * Distinct from {@link WebAuthnAuthenticationChallenge} despite the identical shape — handing a
 * registration challenge to the login flow is a mistake worth catching at compile time.
 */
public record WebAuthnRegistrationChallenge(String optionsJSON, byte[] challenge) {
}
