package com.projectt48.T10.policy;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.exceptions.UnknownRealmException;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The password rule, resolved per realm. */
public final class Password {

    /** T10's rule, for every realm that overrides nothing — and the fallback when none is known. */
    private static final PasswordPolicySupport DEFAULT_POLICY = new PasswordPolicySupport() {
    };

    private Password() {
        // utility class
    }

    /**
     * The rule actually in force on this realm: what its code declares, hardened by whatever an
     * administrator added from the panel (see {@link EffectivePasswordPolicy}).
     */
    public static PasswordPolicySupport policyOf(String realmId) {
        PasswordPolicySupport declared = declaredPolicyOf(realmId);
        return AppContext.get().getPasswordPolicyOverrideService().load(realmId)
                .filter(override -> !override.isEmpty())
                .<PasswordPolicySupport>map(override -> new EffectivePasswordPolicy(declared, override))
                .orElse(declared);
    }

    /**
     * The policy this realm declared IN CODE, T10's own when nothing is registered yet — ignoring
     * anything an administrator added.
     *
     * @throws UnknownRealmException no realm bears this name
     */
    public static PasswordPolicySupport declaredPolicyOf(String realmId) {
        if (!AppContext.isInitialized()) {
            return DEFAULT_POLICY;
        }
        try {
            AppConfig config = AppContext.get().getConfig(realmId);
            Class<? extends FullRealmDefinition> realmClass = (config != null) ? config.getRealmClass() : null;
            return (realmClass != null) ? Definitions.of(realmClass) : DEFAULT_POLICY;
        } catch (IllegalStateException noRealmYet) {
            return DEFAULT_POLICY;
        }
    }

    /** Whether this password satisfies realmId's rule. */
    public static boolean isValid(String realmId, String password) {
        return matches(policyOf(realmId), password);
    }

    /** Whether this password satisfies this policy. */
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
     * The rule as a sentence in the visitor's language, built from the realm's actual policy — so a
     * realm that changed the rule cannot end up displaying the one it no longer applies.
     */
    public static String requirementsMessage(String realmId, HttpSession session) {
        PasswordPolicySupport policy = policyOf(realmId);
        Locale locale = I18n.getLocale(session);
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
     * The rule in a few words, for the logs and exceptions of a key held to it (an ALTCHA key):
     * no language there, the screens say it with {@link #requirementsMessage}.
     */
    public static String ruleSummary(PasswordPolicySupport policy) {
        List<String> parts = new ArrayList<>();
        parts.add("at least " + effectiveMinLength(policy) + " characters");
        if (policy.passwordRequiresUppercase()) {
            parts.add("an uppercase letter");
        }
        if (policy.passwordRequiresLowercase()) {
            parts.add("a lowercase letter");
        }
        if (policy.passwordRequiresDigit()) {
            parts.add("a digit");
        }
        String special = specialCharacters(policy);
        if (!special.isEmpty()) {
            parts.add("one of " + special);
        }
        return String.join(", ", parts);
    }

    /** The minimum actually applied. */
    public static int effectiveMinLength(PasswordPolicySupport policy) {
        return Math.max(policy.passwordMinLength(), PasswordPolicySupport.ABSOLUTE_MIN_LENGTH);
    }

    public static String specialCharacters(PasswordPolicySupport policy) {
        String special = policy.passwordSpecialCharacters();
        return (special != null) ? special : "";
    }

    private static String translate(String bundle, String key, Locale locale) {
        return I18n.getInstance().get(bundle, key, locale);
    }

    /** "a, b et c" — the conjunction comes from the bundle, since its position is not universal. */
    private static String join(List<String> parts, String and) {
        if (parts.size() == 1) {
            return parts.getFirst();
        }
        String head = String.join(", ", parts.subList(0, parts.size() - 1));
        return head + " " + and + " " + parts.getLast();
    }
}
