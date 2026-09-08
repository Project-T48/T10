package com.projectt48.T10.policy;

import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

/**
 * The realm's declared rule and an administrator's additions, combined — <b>always the stricter of
 * the two</b>.
 * <p>
 * This one rule is what makes the admin screen safe. An administrator can raise the minimum length,
 * add a required character class, raise the hash level; nothing they can save removes a requirement
 * the developer wrote. So a stored file cannot weaken an application, a stale file cannot either,
 * and neither can a hand-edited one — the merge, not the screen's validation, is what guarantees
 * it. The screen refuses a weaker value only so the administrator is told, rather than saving
 * something that quietly has no effect.
 * <p>
 * It is also self-healing in the other direction: if the code later tightens past what an
 * administrator had set, the code's value simply wins from that build on, with nothing to migrate.
 * <p>
 * Two settings are never taken from the override, because "stricter" has no meaning for them — see
 * {@link PasswordPolicyOverride}.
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

    /**
     * The higher of the two. {@code enumLevel} is ordered by strength (low, normal, high,
     * critical), which is what makes "higher" meaningful here and what makes
     * {@link #passwordHashType()} below deliberately absent from the screen.
     */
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
