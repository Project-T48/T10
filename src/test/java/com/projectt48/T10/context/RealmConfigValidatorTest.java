package com.projectt48.T10.context;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.RealmConfigOverrideStore;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.realm.T13;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RealmConfigOverride;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * The realm configuration checks, and the line between refusing to start and merely saying so.
 * <p>
 * What is exercised here is mostly {@code problemsFor} rather than {@code validateRealms}: a
 * deliberately broken realm must never be pushed into AppContext, which is a process-wide
 * singleton with no reset — registering one would leave every later test class judging it too.
 */
class RealmConfigValidatorTest extends AppContextTestBase {

    private static final String UNREGISTERED_REALM = "T12";

    @AfterEach
    void clearWhatTheseTestsWrote() {
        AppContext.get().resetCaptchaConfig(HOST_REALM);
        RealmConfigOverrideStore.remove(UNREGISTERED_REALM);
    }

    private static List<String> problems(AppConfig config) {
        return RealmConfigValidator.problemsFor(AppContext.get(), config);
    }

    @Test
    @DisplayName("A coherent realm has nothing to report")
    void coherentRealmIsAccepted() {
        assertTrue(problems(new AppConfig(T12.class).withAppName("Application")).isEmpty());
    }

    @Test
    @DisplayName("The realms this test suite runs on pass the check that now gates startup")
    void registeredRealmsAreValid() {
        // End-to-end rather than per-rule: this is the call register() makes, on the real registry.
        assertDoesNotThrow(RealmConfigValidator::validateRealms);
        assertDoesNotThrow(RealmConfigValidator::validateAtStartup);
    }

    @Test
    @DisplayName("A host module's technical realm is a legitimate configuration")
    void hostTechnicalRealmIsAccepted() {
        // Regression: this was refused, and it took down an application whose console realm is
        // exactly this shape (libertyDbConnect-ui) — no accounts, login disabled, existing only to
        // give screens an identity and carry their translations, reached through anyRealm = true.
        assertTrue(problems(new AppConfig(T12.class)
                .withTechnicalRealm()
                .withLoginDisabled()
                .withSelfRegistrationDisabled()).isEmpty());

        assertTrue(problems(new AppConfig(T12.class).withTechnicalRealm()).isEmpty(),
                "Le seul marqueur technique ne rend pas une configuration invalide");
    }

    @Test
    @DisplayName("The internal technical realm keeps its own flag without complaint")
    void t10sOwnTechnicalRealmIsFine() {
        assertTrue(problems(new AppConfig(T10.class).withTechnicalRealm()).isEmpty());
    }

    @Test
    @DisplayName("A technical realm cannot become the default one, so there is nothing to refuse")
    void technicalRealmIsNeverDefault() {
        // No check needed: AppConfig makes the state unrepresentable — see AppConfigTest.
        AppConfig config = new AppConfig(T12.class).withTechnicalRealm().withDefaultRealm();

        assertFalse(config.isDefaultRealm());
        assertTrue(problems(config).isEmpty());
    }

    @Test
    @DisplayName("A captcha declared without its secret is refused")
    void captchaWithoutSecretIsRefused() {
        // The verifiers fail closed on a missing secret (see CaptchaVerifierFactoryTest), so this
        // realm gates its anonymous forms and then rejects every submission to them.
        List<String> found = problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.TURNSTILE, "cle-site", null));

        assertEquals(1, found.size(), "Attendu un seul problème : " + found);
        assertTrue(found.get(0).contains("secrète"), found.get(0));
    }

    @Test
    @DisplayName("Turnstile without a site key is refused, Altcha without one is not")
    void onlyTurnstileNeedsASiteKey() {
        List<String> turnstile = problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.TURNSTILE, "  ", "cle-secrete"));
        assertEquals(1, turnstile.size(), "Attendu un seul problème : " + turnstile);
        assertTrue(turnstile.get(0).contains("site"), turnstile.get(0));

        // Altcha's challenge is served by T10 itself — an empty site key there means nothing.
        assertTrue(problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.ALTCHA, null, "cle-secrete")).isEmpty());
    }

    @Test
    @DisplayName("A password rule under the absolute floor is refused")
    void passwordMinLengthFloorIsEnforced() {
        // The realm's rule is its own — except this. Refused rather than clamped, so a host cannot
        // believe a policy is in force that T10 quietly replaced.
        List<String> found = problems(new AppConfig(T13.class));

        assertEquals(1, found.size(), "Attendu un seul problème : " + found);
        assertTrue(found.get(0).contains("passwordMinLength"), found.get(0));
        assertTrue(found.get(0).contains(String.valueOf(PasswordPolicySupport.ABSOLUTE_MIN_LENGTH)), found.get(0));
    }

    @Test
    @DisplayName("The realms this suite runs on declare an acceptable password rule")
    void suiteRealmsPassThePolicyCheck() {
        assertTrue(problems(new AppConfig(T12.class)).isEmpty());
    }

    @Test
    @DisplayName("An incomplete captcha saved from the admin screen warns but never blocks")
    void adminSavedCaptchaIsNeverBlocking() {
        // Refusing to boot over a value someone saved from inside the application would lock them
        // out of the screen where they would undo it.
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "cle-site", "   ");

        assertTrue(problems(AppContext.get().getConfig(HOST_REALM)).isEmpty(),
                "Une valeur venue de l'écran d'administration ne doit jamais bloquer le démarrage");
    }

    @Test
    @DisplayName("withDeleteOldConfig() drops the stored configuration instead of inheriting it")
    void deleteOldConfigLetsTheCodeWinAgain() {
        // The trap it answers: an override is seeded at a realm's first registration and wins
        // over the code from then on, so a realm that gave up withDefaultRealm() stayed default
        // and a rename never took.
        RealmConfigOverrideStore.save(new RealmConfigOverride(
                UNREGISTERED_REALM, "Ancien nom", true, false, true, true, 15));

        AppContext.registerRealm(new AppConfig(T12.class)
                        .withAppName("Nouveau nom")
                        .withDeleteOldConfig(),
                dbManager, AppContext.get().getKeyService());

        AppConfig registered = AppContext.get().getConfig(UNREGISTERED_REALM);
        assertEquals("Nouveau nom", registered.getAppName(), "Le nom du code doit l'emporter");
        assertFalse(registered.isDefaultRealm(), "Le drapeau par défaut persisté doit avoir disparu");
        assertTrue(registered.isLoginAllowed(), "La connexion désactivée persistée doit avoir disparu");

        RealmConfigOverride reseeded = RealmConfigOverrideStore.load(UNREGISTERED_REALM)
                .orElseThrow(() -> new AssertionError("Un override neuf doit être réamorcé"));
        assertEquals("Nouveau nom", reseeded.appName(), "Le fichier doit être réécrit depuis le code");
        assertFalse(reseeded.defaultRealm());

        assertFalse(registered.isDeleteOldConfig(),
                "La directive doit être consommée : sinon chaque enregistrement effacerait "
                        + "l'enregistrement admin qui vient d'avoir lieu");
    }
}
