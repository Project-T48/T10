package com.projectt48.T10.functions;

import com.projectt48.T10.enums.Length;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.Password;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every random string T10 draws — identifiers, codes, rescue keys, generated passwords. */
public final class RandomText {

    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZazertyuiopqsdfghjklmwxcvbn0123456789";
    private static final String NUMERIC = "0123456789";
    private static final String HEXADECIMAL = "0123456789abcdef";

    // Readable characters: no O/0, no I/l/1
    public static final String READABLE_UPPERCASE = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    public static final String READABLE_LOWERCASE = "abcdefghijkmnopqrstuvwxyz";
    public static final String READABLE_DIGITS = "23456789";
    private static final String READABLE_CHARS = READABLE_UPPERCASE + READABLE_LOWERCASE + READABLE_DIGITS;

    // Single reusable SecureRandom for security-sensitive generation (avoids predictability issues)
    private static final SecureRandom secureRnd = new SecureRandom();

    /** Original generator: classic alphanumeric with a dash every 5 characters. */
    public static String generate(Length length) {
        int nb = 5;
        StringBuilder salt = new StringBuilder();
        while (salt.length() < length.getValue()) {
            if (salt.length() == nb && length.getValue() > nb + 1) {
                salt.append("-");
                nb = nb + 5;
            } else {
                salt.append(pick(ALPHANUMERIC));
            }
        }
        return salt.toString();
    }

    /** Generates a digits-only ID (e.g. OTP codes, short validation tokens). */
    public static String generateNumeric(Length length) {
        return draw(NUMERIC, length.getValue());
    }

    /** Generates a hexadecimal ID (0-9, a-f). */
    public static String generateHex(Length length) {
        return draw(HEXADECIMAL, length.getValue());
    }

    /** Generates a cryptographically secure token with no visually confusable characters. */
    public static String generateSecureRescueKey(Length length) {
        return draw(READABLE_CHARS, length.getValue());
    }

    /** One character of the alphabet. */
    public static char pick(String alphabet) {
        return alphabet.charAt(secureRnd.nextInt(alphabet.length()));
    }

    /** Shuffles in place, with the same SecureRandom. */
    public static void shuffle(List<?> list) {
        Collections.shuffle(list, secureRnd);
    }

    /**
     * A password satisfying realmId's rule, at least {@code length} characters long.
     *
     * @param length requested length, raised to the realm's minimum when shorter
     * @throws IllegalStateException if the realm's own rule rejects what its own policy produced
     */
    public static String password(String realmId, int length) {
        return password(Password.policyOf(realmId), length, realmId);
    }

    /**
     * Same, against a policy directly — for a caller that already resolved one, and for testing a
     * policy without registering a realm to carry it.
     */
    public static String password(PasswordPolicySupport policy, int length) {
        return password(policy, length, "(policy)");
    }

    private static String password(PasswordPolicySupport policy, int length, String origin) {
        String special = Password.specialCharacters(policy);
        int target = Math.max(length, Password.effectiveMinLength(policy));

        List<Character> chars = new ArrayList<>(target);
        if (policy.passwordRequiresUppercase()) {
            chars.add(RandomText.pick(RandomText.READABLE_UPPERCASE));
        }
        if (policy.passwordRequiresLowercase()) {
            chars.add(RandomText.pick(RandomText.READABLE_LOWERCASE));
        }
        if (policy.passwordRequiresDigit()) {
            chars.add(RandomText.pick(RandomText.READABLE_DIGITS));
        }
        if (!special.isEmpty()) {
            chars.add(RandomText.pick(special));
        }

        String pool = RandomText.READABLE_UPPERCASE + RandomText.READABLE_LOWERCASE + RandomText.READABLE_DIGITS + special;
        while (chars.size() < target) {
            chars.add(RandomText.pick(pool));
        }
        RandomText.shuffle(chars);

        StringBuilder generated = new StringBuilder(chars.size());
        chars.forEach(generated::append);
        String password = generated.toString();

        if (!Password.matches(policy, password)) {
            throw new IllegalStateException("[T10] La règle de mot de passe de [" + origin
                    + "] rejette ce que sa propre politique produit — vérifiez PasswordPolicySupport "
                    + "sur ce realm.");
        }
        return password;
    }

    private static String draw(String alphabet, int length) {
        StringBuilder drawn = new StringBuilder(length);
        while (drawn.length() < length) {
            drawn.append(pick(alphabet));
        }
        return drawn.toString();
    }
}
