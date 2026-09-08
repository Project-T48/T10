package com.projectt48.T10.interfaces;

import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

/**
 * What a realm gets to decide about passwords: the rule a new password must satisfy, and how it is
 * hashed.
 * <p>
 * Every method has a default, so a realm that ignores this interface keeps T10's rule — 14
 * characters with an upper case, a lower case, a digit and a special — hashed with PBKDF2 at
 * {@code enumLevel.high}.
 *
 * <h2>The rule applies to what is written, never to what is verified</h2>
 * These values are read when a password is CREATED or CHANGED. An existing account is never
 * re-judged: tightening the rule does not lock anyone out, it only applies from their next change.
 * Same for the hash — every stored hash carries the level and algorithm it was made with (see
 * UserDataBase#findPasswordHashOutput), so verification keeps using the parameters of that
 * password, and raising {@link #passwordHashLevel()} costs nobody their account.
 *
 * <h2>It also drives generation</h2>
 * T10 generates passwords in two places — the bootstrap administrator, and the placeholder for a
 * federated (OIDC) account. Both generate against this policy, so a realm cannot end up with a
 * generated password its own rule would reject.
 *
 * <h2>The one thing that is not negotiable</h2>
 * {@link #passwordMinLength()} is floored at {@value #ABSOLUTE_MIN_LENGTH} characters, and a realm
 * declaring less refuses to start (RealmConfigValidator) rather than being silently corrected — a
 * length below that is not a policy choice, it is an authentication library agreeing to be
 * useless. Everything else, including requiring no character class at all, is yours: length is what
 * carries entropy, and a rule nobody can satisfy without writing the password down protects
 * nothing.
 */
public interface PasswordPolicySupport {

    /** The floor {@link #passwordMinLength()} may not go under — NIST SP 800-63B's own minimum. */
    int ABSOLUTE_MIN_LENGTH = 8;

    /** T10's own rule, applied by every realm that does not override these methods. */
    int DEFAULT_MIN_LENGTH = 14;

    /**
     * The special characters that satisfy the requirement by default. Deliberately excludes the
     * quote, backslash and backtick families: they survive every path T10 puts a password through,
     * but they are the ones that get mangled by whatever the host puts around it — a shell, a
     * config file, a copy-paste out of an export.
     */
    String DEFAULT_SPECIAL_CHARACTERS = "@$!%*?&#_+=^§-";

    /**
     * Minimum length, {@value #DEFAULT_MIN_LENGTH} by default, never below
     * {@value #ABSOLUTE_MIN_LENGTH}.
     */
    default int passwordMinLength() {
        return DEFAULT_MIN_LENGTH;
    }

    /** Whether at least one A-Z is required. */
    default boolean passwordRequiresUppercase() {
        return true;
    }

    /** Whether at least one a-z is required. */
    default boolean passwordRequiresLowercase() {
        return true;
    }

    /** Whether at least one digit is required. */
    default boolean passwordRequiresDigit() {
        return true;
    }

    /**
     * The characters that count as special, one of which is required — return an empty string to
     * require none. The set is also the one T10's generated passwords draw from, so a character
     * your systems cannot carry is best removed here rather than worked around later.
     */
    default String passwordSpecialCharacters() {
        return DEFAULT_SPECIAL_CHARACTERS;
    }

    /**
     * Hash strength for passwords written from now on. Higher costs more CPU per login, which is
     * the point — but it is charged to the login, so measure before raising it on a realm that
     * authenticates a crowd at nine in the morning.
     */
    default enumLevel passwordHashLevel() {
        return enumLevel.high;
    }

    /** Hash algorithm for passwords written from now on. */
    default enumTypeHash passwordHashType() {
        return enumTypeHash.PBKDF2;
    }
}
