package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * Public view of a registered passkey (Passkeys#listPasskeys) — never carries the public
 * key/attestation itself (see WebAuthnCredentialDataBase for the full credential), only enough to
 * display/delete it host-side.
 */
public record WebAuthnCredentialInfo(String credentialIdBase64, String label) implements Serializable {
}
