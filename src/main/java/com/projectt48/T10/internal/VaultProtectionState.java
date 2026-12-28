package com.projectt48.T10.internal;

import com.projectt48.T10.enums.KeyServerProblem;
import jakarta.annotation.Nullable;

/**
 * Where the protection of the vault stands (VaultProtection) — nothing in it is secret.
 *
 * @param active whether a key seals what is written
 * @param open whether every key the vault needs is in memory: secrets are unavailable otherwise
 * @param sealed the entries the active key seals
 * @param waiting the entries still to be put in the form wanted — sealed by the active key, or in clear
 * once the protection is turned off
 * @param serverSealedAt when the server last sealed the active key, 0 when none is active
 * @param problem what the server last answered, null when it did what was asked or was not asked yet
 * @param problemDetail the same in words, for the log's reader
 */
public record VaultProtectionState(boolean active, boolean open, int sealed, int waiting, long serverSealedAt,
                                   @Nullable KeyServerProblem problem, @Nullable String problemDetail) {
}
