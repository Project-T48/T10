package com.projectt48.T10.context;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.logFacility.LogAPI;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Refuses to let the application start on a realm configuration that cannot work. */
public final class RealmConfigValidator {

    private RealmConfigValidator() {
        // utility class
    }

    /**
     * Everything this class knows how to check.
     *
     * @throws IllegalStateException on any blocking problem, all of them reported together
     */
    public static void validateAll() {
        validateRealms();
        AppLifecycleObserver.requireExplicitDefaultRealm();
    }

    /**
     * The automatic startup verdict — same checks, except that a missing default realm is only
     * reported once a host realm exists (see this class's javadoc).
     *
     * @throws IllegalStateException on any blocking problem
     */
    public static void validateAtStartup() {
        if (!T10Instance.isGiven()) {
            // Not thrown: a host may still register its realms after the platform's startup.
            LogAPI.errorFor("T10", "RealmConfigValidator", "[T10] Startup finished and T10 has not started: no default realm "
                    + "registered. Declare it: a realm class whose instance() returns it, "
                    + "registered with new RealmRegister().realm(YourRealm.class).register().", null);
            return;
        }
        validateRealms();
        if (!hostRealmRegistered()) {
            LogAPI.configFor("T10", "RealmConfigValidator", "[T10] Default realm check deferred: "
                    + "no host realm registered, its absence would prove nothing.");
            return;
        }
        AppLifecycleObserver.requireExplicitDefaultRealm();
    }

    /**
     * Per-realm invariants over every registered realm, plus the one global check that IS
     * conclusive early: two realms both claiming to be the default contradict each other the moment
     * the second one registers.
     *
     * @throws IllegalStateException if any registered realm cannot work as configured
     */
    public static void validateRealms() {
        if (!AppContext.isInitialized()) {
            return;
        }
        AppContext context = AppContext.get();
        List<String> problems = new ArrayList<>();

        for (AppConfig config : context.getAllConfigs().values()) {
            if (config != null) {
                problems.addAll(problemsFor(context, config));
            }
        }

        // Reported as a problem rather than left to propagate, so it lands in the same list as the
        // rest instead of hiding whatever else is wrong behind it.
        try {
            context.resolveDefaultRealm();
        } catch (IllegalStateException e) {
            problems.add(e.getMessage());
        }

        if (!problems.isEmpty()) {
            String refusal = "[T10] Startup refused: " + problems.size()
                    + " realm configuration problem(s)." + System.lineSeparator()
                    + String.join(System.lineSeparator(), problems);
            // Logged before being thrown, as ServletRealmScanner does: the container may not show it.
            LogAPI.errorFor("T10", "RealmConfigValidator", refusal);
            throw new IllegalStateException(refusal);
        }
    }

    /** What is wrong with ONE realm, whether or not it is registered — empty when nothing is. */
    static List<String> problemsFor(AppContext context, AppConfig config) {
        List<String> problems = new ArrayList<>();
        String realmId = config.getRealmId();

        // --- Blocking ---

        // No check for "technical AND default" any more: AppConfig makes that state unrepresentable

        checkCaptcha(context, config, realmId, problems);
        // The expert mode's declaration (RolesSupport): docs/PLAN-PERMISSIONS.md
        problems.addAll(RoleCatalogs.problems(config));
        checkPasswordPolicy(config, realmId, problems);
        checkRest(config, realmId);

        // --- Warnings: real, but an administrator can produce them from the admin screens, and a
        // refusal would lock them out of the screen where they would undo it.

        // A label of the realm's own roles missing from a language: the id shows instead, nothing breaks
        RoleCatalogs.missingLabels(config).forEach(line -> LogAPI.warnFor("T10", "RealmConfigValidator", line));

        if (config.isTechnicalRealm() && config.getRealmClass() != T10.class) {
            // Legitimate, and not T10's alone: a module can ship views and translations without
            // owning any account
            LogAPI.configFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "] declared technical by the host: "
                    + "no administrator account will be created for it and it will appear in no "
                    + "realm selector.");
        }

        if (isDefaultRealm(context, config) && !config.isLoginAllowed()) {
            LogAPI.warnFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "]: default realm with login "
                    + "disabled — any fallback (unknown realmId, session without context) leads to a realm where "
                    + "authentication is refused.");
        }

        String adminEmail = config.getAdminEmail();
        if (adminEmail != null && (!adminEmail.contains("@") || adminEmail.chars().anyMatch(Character::isWhitespace))) {
            LogAPI.warnFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "]: administrator address ["
                    + adminEmail + "] malformed — AdminAccountBootstrap will nonetheless make it the global identity "
                    + "of the administrator account it creates.");
        }

        return problems;
    }

    /**
     * Whether this realm is the default realm in force — an administrator's choice at a start
     * included — or, while two realms claim it in code (reported apart), the one it declares.
     */
    private static boolean isDefaultRealm(AppContext context, AppConfig config) {
        try {
            return config.getRealmId().equals(context.getDefaultRealmId());
        } catch (IllegalStateException e) {
            return config.isDefaultRealm();
        }
    }

    /**
     * A realm that declares a captcha without the secret to verify it against gates its
     * anonymous-facing forms and then rejects every submission — TurnstileVerifier and
     * AltchaVerifier fail closed on a missing secret, which is the right call for a verifier and a
     * dead realm for a visitor.
     */
    private static void checkCaptcha(AppContext context, AppConfig config, String realmId, List<String> problems) {
        if (!context.hasCaptchaComponent()) {
            // Said, not refused: the realm still works, only without the captcha it asked for.
            if (config.hasCaptcha()) {
                LogAPI.warnFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "] declares a captcha ("
                        + config.getCaptchaProvider() + ") but no captcha component is installed (T10-vaadin):"
                        + " the rule does not apply.");
            }
            return;
        }
        boolean fromAdminOverride = context.getCaptchaConfigOverride(realmId).isPresent();
        AppConfig effective = context.resolveCaptchaConfig(config, false);
        CaptchaProvider provider = effective.getCaptchaProvider();

        if (provider == null || provider == CaptchaProvider.NONE) {
            return;
        }

        List<String> missing = new ArrayList<>();
        if (isBlank(effective.getCaptchaSecretKey())) {
            missing.add("secret key (server-side verification)");
        }
        // Only Turnstile renders from a site key (see CaptchaWidget)
        if (provider == CaptchaProvider.TURNSTILE && isBlank(effective.getCaptchaSiteKey())) {
            missing.add("site key (widget rendering)");
        }
        if (missing.isEmpty()) {
            checkAltchaKey(config, realmId, provider, fromAdminOverride, effective.getCaptchaSecretKey(), problems);
            return;
        }

        String detail = "Realm [" + realmId + "]: captcha " + provider + " configured without "
                + String.join(" or ", missing) + " — protected forms will refuse every submission.";
        if (fromAdminOverride) {
            LogAPI.warnFor("T10", "RealmConfigValidator", "[T10] " + detail
                    + " Values coming from the administration screen: fix them from that screen.");
        } else {
            problems.add("- " + detail + " Complete withCaptcha(...) or remove it.");
        }
    }

    /**
     * An ALTCHA key given in code is held to the realm's password rule as declared in code, like a
     * key typed on the screen (AppContext#setCaptchaConfig). One from the screen was checked there,
     * against the rule of that moment: not judged again here.
     */
    private static void checkAltchaKey(AppConfig config, String realmId, CaptchaProvider provider,
                                       boolean fromAdminOverride, String secretKey, List<String> problems) {
        if (provider != CaptchaProvider.ALTCHA || fromAdminOverride) {
            return;
        }
        Class<? extends FullRealmDefinition> realmClass = config.getRealmClass();
        PasswordPolicySupport rule = (realmClass != null) ? Definitions.of(realmClass) : Password.declaredPolicyOf(realmId);
        if (!Password.matches(rule, secretKey)) {
            problems.add("- Realm [" + realmId + "]: the ALTCHA secret key given to withCaptcha(...) does not satisfy "
                    + "the realm's password rule (" + Password.ruleSummary(rule) + "). It is an HMAC key: give a "
                    + "longer, random one.");
        }
    }

    /**
     * The one part of a realm's password policy that is not the realm's to decide: a minimum length
     * under {@link PasswordPolicySupport#ABSOLUTE_MIN_LENGTH}.
     */
    private static void checkPasswordPolicy(AppConfig config, String realmId, List<String> problems) {
        Class<? extends FullRealmDefinition> realmClass = config.getRealmClass();
        if (realmClass == null) {
            return;
        }
        int declared = Definitions.of(realmClass).passwordMinLength();
        if (declared < PasswordPolicySupport.ABSOLUTE_MIN_LENGTH) {
            problems.add("- Realm [" + realmId + "]: passwordMinLength() = " + declared
                    + ", below the absolute minimum of " + PasswordPolicySupport.ABSOLUTE_MIN_LENGTH
                    + " characters. Length is what carries entropy: below it, the rule no longer "
                    + "protects anything. See PasswordPolicySupport.");
        }
    }

    /**
     * A realm that declares REST (RestSupport): said, never refused — without T10-rest nobody reaches
     * it, and a browser step without a page is refused to its clients, one line per step.
     */
    private static void checkRest(AppConfig config, String realmId) {
        Class<? extends FullRealmDefinition> realmClass = config.getRealmClass();
        if (realmClass == null || config.isTechnicalRealm() || !Definitions.of(realmClass).restCapable()) {
            return;
        }
        if (Extensions.restFront().isEmpty()) {
            LogAPI.warnFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "] declares REST (restCapable())"
                    + " but T10-rest is not installed: no REST client reaches it.");
            return;
        }
        Map<HandOffStep, String> pages = Definitions.handOffPagesOf(realmClass);
        for (HandOffStep step : HandOffStep.values()) {
            String page = pages.get(step);
            if (page == null || page.isBlank()) {
                LogAPI.configFor("T10", "RealmConfigValidator", "[T10] Realm [" + realmId + "]: no page for the browser step "
                        + step + " (handOffPages()) — refused to its REST clients when it is needed.");
            }
        }
    }

    /**
     * Whether a realm belonging to the HOST has registered — technical realms do not count, T10's
     * own registers itself from a static initialiser and would answer yes on its own.
     */
    private static boolean hostRealmRegistered() {
        if (!AppContext.isInitialized()) {
            return false;
        }
        return AppContext.get().getAllConfigs().values().stream()
                .anyMatch(config -> config != null && !config.isTechnicalRealm());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
