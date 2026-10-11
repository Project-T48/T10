package com.projectt48.T10.enums;

/**
 * What a column that names a vault entry holds (T10Databases#VAULT_REFERENCES): nothing, a secret
 * the vault still has, or one it has lost. Lost always reads as a refusal — never as nothing, which
 * would switch a protection off (a second factor « not configured »).
 */
public enum SecretState {
    /** Nothing configured: the column is empty. */
    NONE,
    /** The vault answers for it. */
    PRESENT,
    /** The vault no longer has it — or the column carries {@link #MARKER}. */
    LOST;

    /**
     * What the repair of lost secrets (LostSecrets) writes in place of a reference to an entry the
     * vault no longer has. Never an idHash nor an encrypted blob, so never taken for one.
     */
    public static final String MARKER = "T10:LOST";

    /** Whether a stored value is {@link #MARKER}. */
    public static boolean isMarker(String stored) {
        return MARKER.equals(stored);
    }
}
