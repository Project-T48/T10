package com.projectt48.T10.policy;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule that makes the admin screen safe to expose: what an administrator saves can only ever
 * make the password rule stricter.
 * <p>
 * These tests are the guarantee itself, not a check on the form. The screen refuses a weaker value
 * so the administrator is told; the merge below is what makes a weaker value harmless even if it
 * reaches the file by another route — a hand edit, an older build, a restored backup.
 */
class PasswordPolicyOverrideTest extends AppContextTestBase {

    /** The realm's own rule: 14, all three classes, PBKDF2 at high. */
    private static final PasswordPolicySupport DECLARED = new PasswordPolicySupport() {
    };

    @AfterEach
    void dropWhatTheseTestsStored() {
        // Leaving one behind would tighten the rule for every later test class in this JVM — and
        // the accounts they create would start failing validation.
        Accounts.resetPasswordPolicyOverride(HOST_REALM);
    }

    private static PasswordPolicySupport merged(PasswordPolicyOverride override) {
        return new EffectivePasswordPolicy(DECLARED, override);
    }

    private static PasswordPolicyOverride override(int minLength, boolean upper, boolean lower,
                                                   boolean digit, enumLevel level) {
        return new PasswordPolicyOverride(HOST_REALM, minLength, upper, lower, digit,
                level != null ? level.name() : null);
    }

    @Test
    @DisplayName("A longer minimum wins, a shorter one is ignored")
    void minLengthOnlyGoesUp() {
        assertEquals(20, merged(override(20, false, false, false, null)).passwordMinLength());
        assertEquals(14, merged(override(8, false, false, false, null)).passwordMinLength(),
                "Une valeur plus faible ne doit rien changer");
        assertEquals(14, merged(override(PasswordPolicyOverride.MIN_LENGTH_UNSET, false, false, false, null))
                .passwordMinLength(), "Aucune valeur ne doit rien changer");
    }

    @Test
    @DisplayName("A requirement the code imposes cannot be removed")
    void requiredClassesCannotBeDropped() {
        PasswordPolicySupport effective = merged(override(0, false, false, false, null));

        assertTrue(effective.passwordRequiresUppercase());
        assertTrue(effective.passwordRequiresLowercase());
        assertTrue(effective.passwordRequiresDigit());
    }

    @Test
    @DisplayName("A requirement the code does not impose can be added")
    void requiredClassesCanBeAdded() {
        PasswordPolicySupport lenient = new PasswordPolicySupport() {
            @Override
            public boolean passwordRequiresDigit() {
                return false;
            }
        };

        assertFalse(lenient.passwordRequiresDigit());
        assertTrue(new EffectivePasswordPolicy(lenient, override(0, false, false, true, null))
                .passwordRequiresDigit());
    }

    @Test
    @DisplayName("The hash level only goes up")
    void hashLevelOnlyGoesUp() {
        assertEquals(enumLevel.critical,
                merged(override(0, false, false, false, enumLevel.critical)).passwordHashLevel());
        assertEquals(enumLevel.high,
                merged(override(0, false, false, false, enumLevel.low)).passwordHashLevel(),
                "Un niveau plus faible ne doit pas s'appliquer");
        assertEquals(enumLevel.high,
                merged(override(0, false, false, false, null)).passwordHashLevel());
    }

    @Test
    @DisplayName("An unreadable stored level leaves the code's own in force")
    void unknownStoredLevelIsIgnored() {
        // A constant that no longer exists must not fall back to some default that could be lower
        // than what the realm declared.
        PasswordPolicyOverride corrupted =
                new PasswordPolicyOverride(HOST_REALM, 0, false, false, false, "niveau-disparu");

        assertTrue(corrupted.hashLevel().isEmpty());
        assertEquals(enumLevel.high, merged(corrupted).passwordHashLevel());
    }

    @Test
    @DisplayName("Special characters and hash algorithm always come from the code")
    void codeOnlySettingsAreNeverOverridden() {
        PasswordPolicySupport effective = merged(override(20, true, true, true, enumLevel.critical));

        assertEquals(PasswordPolicySupport.DEFAULT_SPECIAL_CHARACTERS, effective.passwordSpecialCharacters());
        assertEquals(enumTypeHash.PBKDF2, effective.passwordHashType());
    }

    @Test
    @DisplayName("The API refuses a value weaker than the realm's, rather than storing a no-op")
    void weakerValuesAreRefusedOutright() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.setPasswordPolicyOverride(HOST_REALM, 10, false, false, false, null),
                "Une longueur inférieure à celle du realm doit être refusée");
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.setPasswordPolicyOverride(HOST_REALM, 0, false, false, false, enumLevel.low),
                "Un niveau de hachage inférieur doit être refusé");

        assertTrue(Accounts.getPasswordPolicyOverride(HOST_REALM).isEmpty(),
                "Un refus ne doit rien enregistrer");
    }

    @Test
    @DisplayName("What the panel saves applies immediately, to validation and to generation")
    void savedPolicyAppliesEverywhere() {
        assertTrue(Accounts.isPasswordValid(HOST_REALM, "MotDePasse2024!"), "14 caractères passent avant");

        Accounts.setPasswordPolicyOverride(HOST_REALM, 20, false, false, false, null);

        assertFalse(Accounts.isPasswordValid(HOST_REALM, "MotDePasse2024!"),
                "et ne passent plus après le durcissement");
        assertEquals(20, Accounts.getPasswordPolicy(HOST_REALM).passwordMinLength());
        assertEquals(14, Accounts.getDeclaredPasswordPolicy(HOST_REALM).passwordMinLength(),
                "La règle du code, elle, n'a pas bougé");
        assertEquals(20, Password.generate(HOST_REALM, 14).length(),
                "Le générateur suit la règle durcie, sinon le compte admin d'un nouveau realm serait refusé");
    }

    @Test
    @DisplayName("Resetting gives the realm's own rule back")
    void resetRestoresTheCodeRule() {
        Accounts.setPasswordPolicyOverride(HOST_REALM, 24, false, false, false, enumLevel.critical);
        assertEquals(24, Accounts.getPasswordPolicy(HOST_REALM).passwordMinLength());

        Accounts.resetPasswordPolicyOverride(HOST_REALM);

        assertEquals(14, Accounts.getPasswordPolicy(HOST_REALM).passwordMinLength());
        assertEquals(enumLevel.high, Accounts.getPasswordPolicy(HOST_REALM).passwordHashLevel());
        assertTrue(Accounts.getPasswordPolicyOverride(HOST_REALM).isEmpty());
    }
}
