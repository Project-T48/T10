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

/**
 * Refuses to let the application start on a realm configuration that cannot work.
 * <p>
 * Same reasoning as {@link com.projectt48.T10.security.ServletRealmScanner}, applied to realms
 * instead of servlets: everything checked here is knowable at registration, so the failure belongs
 * on the deployment rather than on the first visitor who happens to hit the broken path. Before
 * this, the check existed but was opt-in — a host that never called
 * {@code Realms.validateConfiguration()} started normally on a configuration T10 already knew was
 * wrong, and found out at the first navigation, or never.
 *
 * <h2>Two kinds of verdict, because they are not knowable at the same moment</h2>
 * <b>Per-realm</b> invariants ({@link #validateRealms()}) are conclusive as soon as the realm is
 * registered: nothing a later registration adds can make a realm that contradicts itself correct.
 * They run at the end of every {@code register()}, so the host's own stack trace points at the
 * call that introduced the problem.
 * <p>
 * <b>The global</b> invariant — exactly one realm marked {@code withDefaultRealm()} — is not.
 * A host registering three realms declares the default on one of them, and which one is not known
 * until the last {@code register()} has run. Judged at each call it would fail on the first, so it
 * is judged once, at the latest defined moment there is: after every startup observer has run
 * (see {@code T10StartupListener}). The absence of a default realm is only ever reported when at
 * least one HOST realm is registered — T10's own technical realm registers itself from a static
 * initialiser, so its presence proves nothing, and a Quarkus dev-mode reload that restored nothing
 * must not be turned into a refusal to boot over realms the host will supply again.
 *
 * <h2>Refuse or warn</h2>
 * Refusing to start is for a configuration that is broken whatever anyone does next, and that a
 * rebuild fixes. A configuration an administrator can produce from the admin screens is warned
 * about instead, never blocked: a check that refuses to boot over a value someone saved from
 * inside the application locks them out of the very screen where they would undo it.
 */
public final class RealmConfigValidator {

    private RealmConfigValidator() {
        // utility class
    }

    /**
     * Everything this class knows how to check. The explicit host-facing verdict, behind
     * {@code Realms.validateConfiguration()}: no stand-down, since a host that asks the question
     * wants the answer, and "no realm at all" is itself an answer.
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
     * conclusive early: two realms both claiming to be the default contradict each other the
     * moment the second one registers.
     * <p>
     * Every problem is collected before throwing rather than failing on the first: someone who got
     * one realm wrong has usually got the next one wrong the same way, and a rebuild per problem
     * is a miserable way to find that out.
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

    /**
     * What is wrong with ONE realm, whether or not it is registered — empty when nothing is.
     * Warnings are logged here rather than returned: they are not part of the verdict.
     * <p>
     * Takes the context explicitly, and judges a config that has never been registered, so the
     * rules can be exercised one at a time without pushing a deliberately broken realm into a
     * process-wide singleton that has no reset.
     */
    static List<String> problemsFor(AppContext context, AppConfig config) {
        List<String> problems = new ArrayList<>();
        String realmId = config.getRealmId();

        // --- Blocking ---

        if (config.isTechnicalRealm() && config.getRealmClass() != T10.class) {
            // A technical realm is T10's own fallback anchor, not a shape a host realm can take:
            // it owns no accounts, gets no admin bootstrap (AdminAccountBootstrap) and is hidden
            // from every admin-facing realm list. A host realm marked this way looks registered
            // and quietly does nothing.
            problems.add("- Realm [" + realmId + "] : withTechnicalRealm() est réservé au realm interne de T10. "
                    + "Un realm hôte marqué ainsi n'a ni compte administrateur créé, ni place dans les écrans "
                    + "d'administration. Retirez withTechnicalRealm().");
        }

        if (config.isTechnicalRealm() && config.isDefaultRealm()) {
            // Same rule AppContext#setDefaultRealm already refuses at runtime, applied where the
            // configuration is declared: as fallback for every unknown realmId, a realm nobody can
            // authenticate on sends every one of those visitors nowhere.
            problems.add("- Realm [" + realmId + "] : un realm technique ne peut pas être le realm par défaut, "
                    + "la connexion y est impossible. Marquez withDefaultRealm() sur un realm applicatif.");
        }

        checkCaptcha(context, config, realmId, problems);
        checkPasswordPolicy(config, realmId, problems);

        // --- Warnings: real, but an administrator can produce them from the admin screens, and a
        // refusal would lock them out of the screen where they would undo it. ---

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
     * <p>
     * Blocking only when the values come from the host's code, where a rebuild fixes them. When an
     * administrator has saved a captcha override (CaptchaConfigService), the same state is a
     * warning: refusing to boot over it would take away the screen they saved it from.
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
        // Only Turnstile renders from a site key (see CaptchaWidget); Altcha's challenge is served
        // by T10 itself, so an empty site key there means nothing.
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
     * <p>
     * Refused rather than clamped, and refused at startup rather than at the first registration
     * form: silently applying a stricter rule than the one the code declares would leave a host
     * believing its own policy is in force. Everything else in the policy — which character classes,
     * which special characters, no class at all — is the realm's call and is not judged here.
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
     * own registers itself from a static initialiser and would answer yes on its own. Same
     * predicate, and the same reason for it, as ServletRealmScanner's.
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
