package com.projectt48.T10.policy;

import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule, and the generator that has to satisfy it — tested against policies directly rather than
 * through a realm, so each rule is exercised alone.
 */
@Tag("credentials")
class PasswordTest {

    /** T10's own rule: what every realm gets without overriding anything. */
    private static final PasswordPolicySupport DEFAULT = new PasswordPolicySupport() {
    };

    @Test
    @DisplayName("A password meeting every rule is accepted")
    void validPasswordIsAccepted() {
        assertTrue(Password.matches(DEFAULT, "MotDePasse2024!"));
        assertTrue(Password.matches(DEFAULT, "Abcdefghijkl1@"));
    }

    @ParameterizedTest(name = "rejected: {0}")
    @DisplayName("Each missing requirement is rejected on its own")
    @ValueSource(strings = {
            "Court1@",              // too short (< 14)
            "minusculesque1@ok",    // no capital letter
            "MAJUSCULES1@OKAY",     // no lowercase letter
            "MotDePasseSans@",      // no digit
            "MotDePasse2024xy"      // no special character
    })
    void invalidPasswordsAreRejected(String password) {
        assertFalse(Password.matches(DEFAULT, password));
    }

    @Test
    @DisplayName("Null and empty are rejected without throwing")
    void nullAndEmptyAreRejected() {
        assertFalse(Password.matches(DEFAULT, null));
        assertFalse(Password.matches(DEFAULT, ""));
        assertFalse(Password.matches(null, "MotDePasse2024!"));
    }

    @Test
    @DisplayName("The minimum length is enforced exactly at the boundary")
    void lengthBoundaryIsExact() {
        // An off-by-one here silently weakens every password created afterwards.
        String oneShort = "Abcdefghijk1@";
        String exactly = "Abcdefghijkl1@";

        assertFalse(Password.matches(DEFAULT, oneShort), oneShort.length() + " characters must be refused");
        assertTrue(Password.matches(DEFAULT, exactly), exactly.length() + " characters must be accepted");
    }

    @Test
    @DisplayName("A realm's own rule is what applies, not T10's")
    void aRealmRuleReplacesTheDefault() {
        PasswordPolicySupport relaxed = new PasswordPolicySupport() {
            @Override
            public int passwordMinLength() {
                return 8;
            }

            @Override
            public boolean passwordRequiresDigit() {
                return false;
            }

            @Override
            public String passwordSpecialCharacters() {
                return "";
            }
        };

        assertTrue(Password.matches(relaxed, "abcdefgH"), "8 letters suffice under this rule");
        assertFalse(Password.matches(DEFAULT, "abcdefgH"), "and remain refused under T10's");
        assertFalse(Password.matches(relaxed, "abcdefg"), "the length is still enforced");
    }

    @Test
    @DisplayName("A realm's own special characters are the ones that count")
    void specialCharacterSetIsTheRealms() {
        PasswordPolicySupport onlyDots = new PasswordPolicySupport() {
            @Override
            public String passwordSpecialCharacters() {
                return ".";
            }
        };

        assertTrue(Password.matches(onlyDots, "MotDePasse2024."));
        assertFalse(Password.matches(onlyDots, "MotDePasse2024!"),
                "a special character outside the realm's list does not count");
    }

    @Test
    @DisplayName("A special-character set is never read as a regular expression")
    void specialCharactersAreNotARegex() {
        // "a-z]" inside a character class would either explode or match every letter.
        PasswordPolicySupport hostile = new PasswordPolicySupport() {
            @Override
            public String passwordSpecialCharacters() {
                return "a-z]";
            }
        };

        // No 'a' and no 'z' anywhere in these, so only the intended character decides.
        assertTrue(Password.matches(hostile, "MotDePosse2024]"), "']' belongs to the set");
        assertTrue(Password.matches(hostile, "MotDePosse2024-"), "'-' too");
        // Contains o, s, e
        assertFalse(Password.matches(hostile, "MotDePosse2024#"),
                "'#' is not in it, and 'a-z' must not be read as a range");
    }

    @Test
    @DisplayName("The floor holds even if a policy declares less")
    void absoluteMinimumIsNeverGoneUnder() {
        // A registered realm declaring this refuses to start (RealmConfigValidator)
        PasswordPolicySupport tooShort = new PasswordPolicySupport() {
            @Override
            public int passwordMinLength() {
                return 4;
            }
        };

        assertEquals(PasswordPolicySupport.ABSOLUTE_MIN_LENGTH, Password.effectiveMinLength(tooShort));
        assertFalse(Password.matches(tooShort, "Ab1@"), "4 characters remain refused");
    }

    @Test
    @DisplayName("What the generator produces, the rule accepts — including a custom rule")
    void generatedPasswordsSatisfyTheirOwnPolicy() {
        // The failure this prevents: a realm tightens its rule, and the very first admin account of
        // every new realm can no longer be created because the generator did not follow.
        PasswordPolicySupport custom = new PasswordPolicySupport() {
            @Override
            public int passwordMinLength() {
                return 24;
            }

            @Override
            public String passwordSpecialCharacters() {
                return "._-";
            }
        };

        for (int i = 0; i < 50; i++) {
            String fromDefault = RandomText.password(DEFAULT, 20);
            assertTrue(Password.matches(DEFAULT, fromDefault), fromDefault);
            assertEquals(20, fromDefault.length());

            String fromCustom = RandomText.password(custom, 20);
            assertTrue(Password.matches(custom, fromCustom), fromCustom);
            assertEquals(24, fromCustom.length(), "the requested length is raised to the realm's minimum");
            assertTrue(fromCustom.chars().anyMatch(c -> "._-".indexOf(c) >= 0),
                    "the special character must come from the realm's set: " + fromCustom);
            assertTrue(fromCustom.chars().noneMatch(c -> "@$!%*?&#+=^§".indexOf(c) >= 0),
                    "and no other must appear: " + fromCustom);
        }
    }

    @Test
    @DisplayName("A policy requiring no character class still generates a usable password")
    void noRequiredClassStillGenerates() {
        PasswordPolicySupport lengthOnly = new PasswordPolicySupport() {
            @Override
            public boolean passwordRequiresUppercase() {
                return false;
            }

            @Override
            public boolean passwordRequiresLowercase() {
                return false;
            }

            @Override
            public boolean passwordRequiresDigit() {
                return false;
            }

            @Override
            public String passwordSpecialCharacters() {
                return "";
            }
        };

        String generated = RandomText.password(lengthOnly, 16);
        assertEquals(16, generated.length());
        assertTrue(Password.matches(lengthOnly, generated));
    }
}
