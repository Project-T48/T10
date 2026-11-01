package com.projectt48.T10.records;

import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.io.Serializable;
import java.util.Locale;
import java.util.Optional;

/**
 * What an administrator added to a realm's password rule, from the admin panel.
 *
 * @param minLength 0 means the administrator set none
 * @param hashLevelName {@code enumLevel} constant name, null or unknown meaning none was set
 * @param rotationDays a PasswordRotation day count, 0 meaning none was set
 */
public record PasswordPolicyOverride(String realmId, int minLength, boolean requireUppercase,
                                     boolean requireLowercase, boolean requireDigit,
                                     String hashLevelName, int rotationDays)
        implements Serializable {

    /** {@code minLength} value meaning "the administrator never set this". */
    public static final int MIN_LENGTH_UNSET = 0;

    public PasswordPolicyOverride {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId is required for a PasswordPolicyOverride.");
        }
        if (minLength < 0) {
            minLength = MIN_LENGTH_UNSET;
        }
        // A value no version wrote: as if never set, the code's declaration holds.
        rotationDays = PasswordRotation.fromDays(rotationDays).getDays();
    }

    /** The rule before a rotation could be set here: none. */
    public PasswordPolicyOverride(String realmId, int minLength, boolean requireUppercase, boolean requireLowercase,
                                  boolean requireDigit, String hashLevelName) {
        this(realmId, minLength, requireUppercase, requireLowercase, requireDigit, hashLevelName,
                PasswordRotation.NONE.getDays());
    }

    /** The stored day count as its constant — never null. */
    public PasswordRotation rotation() {
        return PasswordRotation.fromDays(rotationDays);
    }

    /** Whether an administrator actually set a minimum length. */
    public boolean hasMinLength() {
        return minLength != MIN_LENGTH_UNSET;
    }

    /**
     * The stored hash level, empty when none was set or the name no longer maps to a constant — an
     * unreadable value must leave the code's own level in force, never fall back to some default
     * that could be lower than it.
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
                && hashLevel().isEmpty() && rotation() == PasswordRotation.NONE;
    }
}
