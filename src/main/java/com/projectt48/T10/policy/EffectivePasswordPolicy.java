package com.projectt48.T10.policy;

import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

/**
 * The realm's declared rule and an administrator's additions, combined — always the stricter of the
 * two.
 */
public record EffectivePasswordPolicy(PasswordPolicySupport declared, PasswordPolicyOverride override)
        implements PasswordPolicySupport {

    @Override
    public int passwordMinLength() {
        return override.hasMinLength()
                ? Math.max(declared.passwordMinLength(), override.minLength())
                : declared.passwordMinLength();
    }

    @Override
    public boolean passwordRequiresUppercase() {
        return declared.passwordRequiresUppercase() || override.requireUppercase();
    }

    @Override
    public boolean passwordRequiresLowercase() {
        return declared.passwordRequiresLowercase() || override.requireLowercase();
    }

    @Override
    public boolean passwordRequiresDigit() {
        return declared.passwordRequiresDigit() || override.requireDigit();
    }

    /** Code only: narrowing or widening the set is a trade-off, not a strengthening. */
    @Override
    public String passwordSpecialCharacters() {
        return declared.passwordSpecialCharacters();
    }

    /** The shorter of the two. */
    @Override
    public PasswordRotation passwordRotation() {
        PasswordRotation declaredRotation = declared.passwordRotation();
        return override.rotation().atLeastAsStrictAs(declaredRotation) ? override.rotation() : declaredRotation;
    }

    /** The higher of the two. */
    @Override
    public enumLevel passwordHashLevel() {
        enumLevel declaredLevel = declared.passwordHashLevel();
        return override.hashLevel()
                .filter(stored -> stored.ordinal() > declaredLevel.ordinal())
                .orElse(declaredLevel);
    }

    /** Code only: {@code enumTypeHash} has no order — Argon2id is not "more" than SCrypt. */
    @Override
    public enumTypeHash passwordHashType() {
        return declared.passwordHashType();
    }
}
