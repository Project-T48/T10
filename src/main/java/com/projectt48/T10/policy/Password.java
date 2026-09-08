package com.projectt48.T10.policy;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.functions.i18n;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The password rule, resolved per realm, and the generator that obeys it.
 * <p>
 * Both live here for one reason: a rule and a generator that drift apart produce an account whose
 * own password its own realm rejects. There is one description of the policy
 * ({@link PasswordPolicySupport}, declared by the realm), one thing that judges against it, and one
 * thing that produces values satisfying it.
 *
 * @see PasswordPolicySupport for what a realm may change and what it may not
 */
public final class Password {

    /** T10's rule, for every realm that overrides nothing — and the fallback when none is known. */
    private static final PasswordPolicySupport DEFAULT_POLICY = new PasswordPolicySupport() {
    };

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    // Ambiguity is a support ticket: no I/l/1, no O/0. Someone reads these off a screen.
    private static final String GENERATOR_UPPERCASE = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String GENERATOR_LOWERCASE = "abcdefghijkmnopqrstuvwxyz";
    private static final String GENERATOR_DIGITS = "23456789";

    private Password() {
        // utility class
    }

    /**
     * The rule actually in force on this realm: what its code declares, hardened by whatever an
     * administrator added from the panel (see {@link EffectivePasswordPolicy}).
     * <p>
     * This is what every check and every generator uses. {@link #declaredPolicyOf(String)} is the
     * code's own rule, and exists for the one screen that has to show both.
     */
    public static PasswordPolicySupport policyOf(String realmId) {
        PasswordPolicySupport declared = declaredPolicyOf(realmId);
        return PasswordPolicyOverrideStore.load(realmId)
                .filter(override -> !override.isEmpty())
                .<PasswordPolicySupport>map(override -> new EffectivePasswordPolicy(declared, override))
                .orElse(declared);
    }

    /**
     * The policy this realm declared IN CODE, T10's own when the realm is unknown or nothing is
     * registered yet — ignoring anything an administrator added.
     * <p>
     * Falls back rather than failing: a rule lookup must never be the reason a registration errors
     * out, and the fallback is the strict default, not an absent rule.
     */
    public static PasswordPolicySupport declaredPolicyOf(String realmId) {
        if (!AppContext.isInitialized()) {
            return DEFAULT_POLICY;
        }
        try {
            AppConfig config = AppContext.get().getConfig(realmId);
            Class<? extends FullRealmDefinition> realmClass = (config != null) ? config.getRealmClass() : null;
            return (realmClass != null) ? Definitions.of(realmClass) : DEFAULT_POLICY;
        } catch (RuntimeException e) {
            return DEFAULT_POLICY;
        }
    }

    /** Whether this password satisfies realmId's rule. */
    public static boolean isValid(String realmId, String password) {
        return matches(policyOf(realmId), password);
    }

    /**
     * Whether this password satisfies this policy.
     * <p>
     * Character classes are tested by membership, never by a regular expression built from the
     * policy: {@link PasswordPolicySupport#passwordSpecialCharacters()} is a host-supplied string,
     * and a value like {@code "a-z]"} inside a character class would either explode or, worse,
     * quietly match something else entirely.
     */
    public static boolean matches(PasswordPolicySupport policy, String password) {
        if (policy == null || password == null) {
            return false;
        }
        if (password.length() < effectiveMinLength(policy)) {
            return false;
        }
        if (policy.passwordRequiresUppercase() && password.chars().noneMatch(c -> c >= 'A' && c <= 'Z')) {
            return false;
        }
        if (policy.passwordRequiresLowercase() && password.chars().noneMatch(c -> c >= 'a' && c <= 'z')) {
            return false;
        }
        if (policy.passwordRequiresDigit() && password.chars().noneMatch(c -> c >= '0' && c <= '9')) {
            return false;
        }
        String special = specialCharacters(policy);
        return special.isEmpty() || password.chars().anyMatch(c -> special.indexOf(c) >= 0);
    }

    /**
     * A password satisfying realmId's rule, at least {@code length} characters long.
     * <p>
     * Each required class is placed explicitly and the result shuffled, rather than drawn at random
     * and hoped for: a rule requiring a class the draw happened to miss would fail on some starts
     * and not others, which is the worst kind of bug to meet during an admin bootstrap.
     *
     * @param length requested length, raised to the realm's minimum when shorter
     * @throws IllegalStateException if the realm's own rule rejects what its own policy produced —
     *         loud on purpose, since the alternative is an account nobody can log into
     */
    public static String generate(String realmId, int length) {
        return generate(policyOf(realmId), length, realmId);
    }

    /**
     * Same, against a policy directly — for a caller that already resolved one, and for testing a
     * policy without registering a realm to carry it.
     */
    public static String generate(PasswordPolicySupport policy, int length) {
        return generate(policy, length, "(policy)");
    }

    private static String generate(PasswordPolicySupport policy, int length, String origin) {
        String special = specialCharacters(policy);
        int target = Math.max(length, effectiveMinLength(policy));

        List<Character> chars = new ArrayList<>(target);
        if (policy.passwordRequiresUppercase()) {
            chars.add(pick(GENERATOR_UPPERCASE));
        }
        if (policy.passwordRequiresLowercase()) {
            chars.add(pick(GENERATOR_LOWERCASE));
        }
        if (policy.passwordRequiresDigit()) {
            chars.add(pick(GENERATOR_DIGITS));
        }
        if (!special.isEmpty()) {
            chars.add(pick(special));
        }

        String pool = GENERATOR_UPPERCASE + GENERATOR_LOWERCASE + GENERATOR_DIGITS + special;
        while (chars.size() < target) {
            chars.add(pick(pool));
        }
        Collections.shuffle(chars, SECURE_RANDOM);

        StringBuilder generated = new StringBuilder(chars.size());
        chars.forEach(generated::append);
        String password = generated.toString();

        if (!matches(policy, password)) {
            throw new IllegalStateException("[T10] La règle de mot de passe de [" + origin
                    + "] rejette ce que sa propre politique produit — vérifiez PasswordPolicySupport "
                    + "sur ce realm.");
        }
        return password;
    }

    /**
     * The rule as a sentence in the visitor's language, built from the realm's actual policy — so a
     * realm that changed the rule cannot end up displaying the one it no longer applies.
     */
    public static String requirementsMessage(String realmId, HttpSession session) {
        PasswordPolicySupport policy = policyOf(realmId);
        Locale locale = i18n.getLocale(session);
        String bundle = I18nName.account.getValue();

        List<String> parts = new ArrayList<>();
        parts.add(translate(bundle, "T10PasswordRuleLength", locale)
                .replace("{0}", String.valueOf(effectiveMinLength(policy))));
        if (policy.passwordRequiresUppercase()) {
            parts.add(translate(bundle, "T10PasswordRuleUppercase", locale));
        }
        if (policy.passwordRequiresLowercase()) {
            parts.add(translate(bundle, "T10PasswordRuleLowercase", locale));
        }
        if (policy.passwordRequiresDigit()) {
            parts.add(translate(bundle, "T10PasswordRuleDigit", locale));
        }
        String special = specialCharacters(policy);
        if (!special.isEmpty()) {
            parts.add(translate(bundle, "T10PasswordRuleSpecial", locale).replace("{0}", special));
        }

        return translate(bundle, "T10PasswordRuleIntro", locale) + " "
                + join(parts, translate(bundle, "T10PasswordRuleAnd", locale)) + ".";
    }

    /**
     * The minimum actually applied. Clamped rather than trusted, for the one path a startup check
     * cannot reach: a policy read from a realm that never went through registration. A registered
     * realm declaring less than the floor does not start at all (RealmConfigValidator), which is
     * where that mistake belongs — visible, not silently corrected.
     */
    public static int effectiveMinLength(PasswordPolicySupport policy) {
        return Math.max(policy.passwordMinLength(), PasswordPolicySupport.ABSOLUTE_MIN_LENGTH);
    }

    private static String specialCharacters(PasswordPolicySupport policy) {
        String special = policy.passwordSpecialCharacters();
        return (special != null) ? special : "";
    }

    private static char pick(String alphabet) {
        return alphabet.charAt(SECURE_RANDOM.nextInt(alphabet.length()));
    }

    private static String translate(String bundle, String key, Locale locale) {
        return i18n.getInstance().get(bundle, key, locale);
    }

    /** "a, b et c" — the conjunction comes from the bundle, since its position is not universal. */
    private static String join(List<String> parts, String and) {
        if (parts.size() == 1) {
            return parts.get(0);
        }
        String head = String.join(", ", parts.subList(0, parts.size() - 1));
        return head + " " + and + " " + parts.get(parts.size() - 1);
    }
}
