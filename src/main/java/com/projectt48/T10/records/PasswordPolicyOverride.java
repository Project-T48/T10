package com.projectt48.T10.records;

import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.io.Serializable;
import java.util.Locale;
import java.util.Optional;

/**
 * What an administrator added to a realm's password rule, from the admin panel.
 * <p>
 * <b>Additions only.</b> This never replaces what {@code PasswordPolicySupport} declares in the
 * realm's code: the effective rule is the stricter of the two, field by field (see
 * PasswordPolicyOverrideStore#harden). That is what makes the screen safe to expose — a stored
 * value can tighten the rule for everyone, and can never loosen the one the developer wrote,
 * whatever ends up in this file.
 * <p>
 * Two fields are deliberately absent, because "stricter" is not defined for them: the special
 * character set (narrowing or widening it is a trade-off, not a strengthening) and the hash
 * algorithm ({@code enumTypeHash} has no order — Argon2id is not "more" than SCrypt). Both stay in
 * code.
 *
 * @param minLength      0 means the administrator set none
 * @param hashLevelName  {@code enumLevel} constant name, null or unknown meaning none was set —
 *                       a name rather than the enum, so a file written before this setting
 *                       existed, or naming a constant that has since disappeared, still reads
 *                       (same reasoning as RealmConfigOverride's minute count)
 */
public record PasswordPolicyOverride(String realmId, int minLength, boolean requireUppercase,
                                     boolean requireLowercase, boolean requireDigit,
                                     String hashLevelName)
        implements Serializable {

    /** {@code minLength} value meaning "the administrator never set this". */
    public static final int MIN_LENGTH_UNSET = 0;

    public PasswordPolicyOverride {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId est obligatoire pour un PasswordPolicyOverride.");
        }
        if (minLength < 0) {
            minLength = MIN_LENGTH_UNSET;
        }
    }

    /** Whether an administrator actually set a minimum length. */
    public boolean hasMinLength() {
        return minLength != MIN_LENGTH_UNSET;
    }

    /**
     * The stored hash level, empty when none was set or the name no longer maps to a constant —
     * an unreadable value must leave the code's own level in force, never fall back to some
     * default that could be lower than it.
     */
    public Optional<enumLevel> hashLevel() {
        if (hashLevelName == null || hashLevelName.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(enumLevel.valueOf(hashLevelName.trim().toLowerCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknownConstant) {
            return Optional.empty();
        }
    }

    /** Whether anything at all was added — an empty override is the same as none. */
    public boolean isEmpty() {
        return !hasMinLength() && !requireUppercase && !requireLowercase && !requireDigit
                && hashLevel().isEmpty();
    }
}
