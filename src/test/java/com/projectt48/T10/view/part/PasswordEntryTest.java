package com.projectt48.T10.view.part;

import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.Password;
import com.projectt48.vaadinUi.components.form.row.PasswordPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule handed to vaadinUi's password field must be the realm's: what "Generate" produces has to
 * pass the server check, and what the server accepts must not be refused by the field.
 */
@Tag("credentials")
class PasswordEntryTest {

    /** T10's own rule, special characters "@$!%*?&#_+=^§-" included. */
    private static final PasswordPolicySupport DEFAULT = new PasswordPolicySupport() {
    };

    /** A realm with its own, short list of special characters. */
    private static final PasswordPolicySupport OWN_SPECIALS = new PasswordPolicySupport() {
        @Override
        public String passwordSpecialCharacters() {
            return "§~";
        }
    };

    /** A realm that requires no special character at all. */
    private static final PasswordPolicySupport NO_SPECIAL = new PasswordPolicySupport() {
        @Override
        public String passwordSpecialCharacters() {
            return "";
        }
    };

    @Test
    @DisplayName("Every generated password passes the realm's check")
    void generatedPasswordsPassTheServerCheck() {
        for (PasswordPolicySupport realm : new PasswordPolicySupport[]{DEFAULT, OWN_SPECIALS, NO_SPECIAL}) {
            PasswordPolicy field = PasswordEntry.fieldPolicy(realm);
            // Random output: enough draws that a special character outside the realm's list would
            // show.
            for (int i = 0; i < 2000; i++) {
                String generated = field.generate();
                assertTrue(Password.matches(realm, generated), () -> "refused by the realm: " + generated);
            }
        }
    }

    @Test
    @DisplayName("The field asks for exactly the realm's rule")
    void fieldPolicyMirrorsTheRealm() {
        PasswordPolicy field = PasswordEntry.fieldPolicy(DEFAULT);
        assertEquals(Password.effectiveMinLength(DEFAULT), field.length());
        assertTrue(field.requireSpecial());
        assertEquals(Password.specialCharacters(DEFAULT), field.specialCharacters());

        assertFalse(PasswordEntry.fieldPolicy(NO_SPECIAL).requireSpecial());
    }

    @Test
    @DisplayName("A special character only the realm knows is accepted by the field")
    void realmSpecialCharacterIsAcceptedByTheField() {
        // "§" is in T10's default list but not in vaadinUi's default one.
        String password = "Abcdefghijkl1§";
        assertTrue(Password.matches(DEFAULT, password));

        PasswordPolicy field = PasswordEntry.fieldPolicy(DEFAULT);
        assertTrue(field.isSatisfiedBy(password));
        assertTrue(Pattern.compile(field.fieldPattern()).matcher(password).matches());
    }
}
