package com.projectt48.T10.context;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;

import java.util.ArrayList;
import java.util.List;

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
        validateRealms();
        if (!hostRealmRegistered()) {
            LogAPI.config("RealmConfigValidator", "[T10] Vérification du realm par défaut différée : "
                    + "aucun realm hôte enregistré, l'absence ne prouverait rien.");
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
            throw new IllegalStateException("[T10] Démarrage refusé : " + problems.size()
                    + " problème(s) de configuration de realm." + System.lineSeparator()
                    + String.join(System.lineSeparator(), problems));
        }
    }

    /** What is wrong with ONE realm, whether or not it is registered — empty when nothing is. */
    static List<String> problemsFor(AppContext context, AppConfig config) {
        List<String> problems = new ArrayList<>();
        String realmId = config.getRealmId();

        // --- Blocking ---

        // No check for "technical AND default" any more: AppConfig makes that state unrepresentable

        checkCaptcha(context, config, realmId, problems);
        checkPasswordPolicy(config, realmId, problems);

        // --- Warnings: real, but an administrator can produce them from the admin screens, and a
        // refusal would lock them out of the screen where they would undo it.

        if (config.isTechnicalRealm() && config.getRealmClass() != T10.class) {
            // Legitimate, and not T10's alone: a module can ship views and translations without
            // owning any account
            LogAPI.config("RealmConfigValidator", "[T10] Realm [" + realmId + "] déclaré technique par l'hôte : "
                    + "aucun compte administrateur ne sera créé pour lui et il n'apparaîtra dans aucun "
                    + "sélecteur de realm.");
        }

        if (config.isDefaultRealm() && !config.isLoginAllowed()) {
            LogAPI.warn("RealmConfigValidator", "[T10] Realm [" + realmId + "] : realm par défaut avec la connexion "
                    + "désactivée — tout repli (realmId inconnu, session sans contexte) mène à un realm où "
                    + "l'authentification est refusée.");
        }

        String adminEmail = config.getAdminEmail();
        if (adminEmail != null && (!adminEmail.contains("@") || adminEmail.chars().anyMatch(Character::isWhitespace))) {
            LogAPI.warn("RealmConfigValidator", "[T10] Realm [" + realmId + "] : adresse administrateur ["
                    + adminEmail + "] mal formée — AdminAccountBootstrap en fera malgré tout l'identité globale "
                    + "du compte administrateur créé.");
        }

        return problems;
    }

    /**
     * A realm that declares a captcha without the secret to verify it against gates its
     * anonymous-facing forms and then rejects every submission — TurnstileVerifier and
     * AltchaVerifier fail closed on a missing secret, which is the right call for a verifier and a
     * dead realm for a visitor.
     */
    private static void checkCaptcha(AppContext context, AppConfig config, String realmId, List<String> problems) {
        boolean fromAdminOverride = context.getCaptchaConfigOverride(realmId).isPresent();
        AppConfig effective = context.resolveCaptchaConfig(config, false);
        CaptchaProvider provider = effective.getCaptchaProvider();

        if (provider == null || provider == CaptchaProvider.NONE) {
            return;
        }

        List<String> missing = new ArrayList<>();
        if (isBlank(effective.getCaptchaSecretKey())) {
            missing.add("clé secrète (vérification serveur)");
        }
        // Only Turnstile renders from a site key (see CaptchaWidget)
        if (provider == CaptchaProvider.TURNSTILE && isBlank(effective.getCaptchaSiteKey())) {
            missing.add("clé de site (rendu du widget)");
        }
        if (missing.isEmpty()) {
            return;
        }

        String detail = "Realm [" + realmId + "] : captcha " + provider + " configuré sans "
                + String.join(" ni ", missing) + " — les formulaires protégés refuseront toutes les soumissions.";
        if (fromAdminOverride) {
            LogAPI.warn("RealmConfigValidator", "[T10] " + detail
                    + " Valeurs issues de l'écran d'administration : corrigez-les depuis cet écran.");
        } else {
            problems.add("- " + detail + " Complétez withCaptcha(...) ou retirez-le.");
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
            problems.add("- Realm [" + realmId + "] : passwordMinLength() = " + declared
                    + ", en dessous du minimum absolu de " + PasswordPolicySupport.ABSOLUTE_MIN_LENGTH
                    + " caractères. La longueur est ce qui porte l'entropie : en dessous, la règle ne "
                    + "protège plus rien. Voir PasswordPolicySupport.");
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
