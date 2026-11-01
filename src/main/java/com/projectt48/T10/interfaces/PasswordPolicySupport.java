package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

/**
 * What a realm gets to decide about passwords: the rule a new password must satisfy, and how it is
 * hashed.
 */
public interface PasswordPolicySupport {

    /** The floor {@link #passwordMinLength()} may not go under — NIST SP 800-63B's own minimum. */
    int ABSOLUTE_MIN_LENGTH = 8;

    /** T10's own rule, applied by every realm that does not override these methods. */
    int DEFAULT_MIN_LENGTH = 14;

    /** The special characters that satisfy the requirement by default. */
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
     * require none.
     */
    default String passwordSpecialCharacters() {
        return DEFAULT_SPECIAL_CHARACTERS;
    }

    /**
     * How long a password lasts before its holder must choose another; {@link PasswordRotation#NONE}
     * (the default) for as long as they like. An administrator may shorten it, never lengthen it.
     */
    default PasswordRotation passwordRotation() {
        return PasswordRotation.NONE;
    }

    /** Hash strength for passwords written from now on. */
    default enumLevel passwordHashLevel() {
        return enumLevel.high;
    }

    /** Hash algorithm for passwords written from now on. */
    default enumTypeHash passwordHashType() {
        return enumTypeHash.PBKDF2;
    }
}
