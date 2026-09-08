package com.projectt48.T10.policy;

import com.projectt48.T10.interfaces.PasswordPolicySupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule, and the generator that has to satisfy it — tested against policies directly rather
 * than through a realm, so each rule is exercised alone.
 */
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
            "Court1@",              // trop court (< 14)
            "minusculesque1@ok",    // pas de majuscule
            "MAJUSCULES1@OKAY",     // pas de minuscule
            "MotDePasseSans@",      // pas de chiffre
            "MotDePasse2024xy"      // pas de caractère spécial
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
        String oneShort = "Abcdefghijk1@";       // 13
        String exactly = "Abcdefghijkl1@";       // 14

        assertFalse(Password.matches(DEFAULT, oneShort), oneShort.length() + " caractères doit être refusé");
        assertTrue(Password.matches(DEFAULT, exactly), exactly.length() + " caractères doit être accepté");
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

        assertTrue(Password.matches(relaxed, "abcdefgH"), "8 lettres suffisent sous cette règle");
        assertFalse(Password.matches(DEFAULT, "abcdefgH"), "et restent refusées sous celle de T10");
        assertFalse(Password.matches(relaxed, "abcdefg"), "la longueur reste appliquée");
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
                "un caractère spécial hors de la liste du realm ne compte pas");
    }

    @Test
    @DisplayName("A special-character set is never read as a regular expression")
    void specialCharactersAreNotARegex() {
        // "a-z]" inside a character class would either explode or match every letter. Membership
        // is tested by lookup, so it means exactly those four characters.
        PasswordPolicySupport hostile = new PasswordPolicySupport() {
            @Override
            public String passwordSpecialCharacters() {
                return "a-z]";
            }
        };

        // No 'a' and no 'z' anywhere in these, so only the intended character decides.
        assertTrue(Password.matches(hostile, "MotDePosse2024]"), "']' appartient à l'ensemble");
        assertTrue(Password.matches(hostile, "MotDePosse2024-"), "'-' aussi");
        // Contains o, s, e — every one of which a "a-z" RANGE would have accepted.
        assertFalse(Password.matches(hostile, "MotDePosse2024#"),
                "'#' n'y est pas, et 'a-z' ne doit pas être lu comme un intervalle");
    }

    @Test
    @DisplayName("The floor holds even if a policy declares less")
    void absoluteMinimumIsNeverGoneUnder() {
        // A registered realm declaring this refuses to start (RealmConfigValidator); this covers
        // the policy that never went through registration.
        PasswordPolicySupport tooShort = new PasswordPolicySupport() {
            @Override
            public int passwordMinLength() {
                return 4;
            }
        };

        assertEquals(PasswordPolicySupport.ABSOLUTE_MIN_LENGTH, Password.effectiveMinLength(tooShort));
        assertFalse(Password.matches(tooShort, "Ab1@"), "4 caractères restent refusés");
    }

    @Test
    @DisplayName("What the generator produces, the rule accepts — including a custom rule")
    void generatedPasswordsSatisfyTheirOwnPolicy() {
        // The failure this prevents: a realm tightens its rule, and the very first admin account
        // of every new realm can no longer be created because the generator did not follow.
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
            String fromDefault = Password.generate(DEFAULT, 20);
            assertTrue(Password.matches(DEFAULT, fromDefault), fromDefault);
            assertEquals(20, fromDefault.length());

            String fromCustom = Password.generate(custom, 20);
            assertTrue(Password.matches(custom, fromCustom), fromCustom);
            assertEquals(24, fromCustom.length(), "la longueur demandée est relevée au minimum du realm");
            assertTrue(fromCustom.chars().anyMatch(c -> "._-".indexOf(c) >= 0),
                    "le caractère spécial doit venir de l'ensemble du realm : " + fromCustom);
            assertTrue(fromCustom.chars().noneMatch(c -> "@$!%*?&#+=^§".indexOf(c) >= 0),
                    "et aucun autre ne doit apparaître : " + fromCustom);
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

        String generated = Password.generate(lengthOnly, 16);
        assertEquals(16, generated.length());
        assertTrue(Password.matches(lengthOnly, generated));
    }
}
