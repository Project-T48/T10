package com.projectt48.T10.records;

/**
 * What T10 keeps of a registered passkey to verify its later logins, as stored in
 * userWebAuthnCredential.credentialJson (JSON via GlobalModel, see WebAuthnService).
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param attestedCredentialData the credential id and public key, in webauthn4j's binary form
 * (AttestedCredentialDataConverter), Base64-encoded
 * @param counter the authenticator's signature counter at the last successful use
 * @param uvInitialized whether user verification was performed at registration
 * @param backupEligible whether the authenticator may sync the passkey elsewhere
 * @param backedUp whether it was synced at the last use
 */
public record StoredPasskey(
        String attestedCredentialData,
        long counter,
        boolean uvInitialized,
        boolean backupEligible,
        boolean backedUp
) {
}
