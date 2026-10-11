package com.projectt48.T10.context;

import com.projectt48.T10.testing.T10TestInstance;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.enums.CaptchaProvider;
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
import org.junit.jupiter.api.Tag;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** The realm configuration checks, and the line between refusing to start and merely saying so. */
@Tag("platform")
class RealmConfigValidatorTest extends AppContextTestBase {

    private static final String UNREGISTERED_REALM = "T12";

    @AfterEach
    void clearWhatTheseTestsWrote() {
        AppContext.get().resetCaptchaConfig(HOST_REALM);
        AppContext.get().getRealmConfigOverrideService().removeOverride(UNREGISTERED_REALM);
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
        // exactly this shape (libertyDbConnect-ui)
        assertTrue(problems(new AppConfig(T12.class)
                .withTechnicalRealm()
                .withLoginDisabled()
                .withSelfRegistrationDisabled()).isEmpty());

        assertTrue(problems(new AppConfig(T12.class).withTechnicalRealm()).isEmpty(),
                "The technical marker alone does not make a configuration invalid");
    }

    @Test
    @DisplayName("The internal technical realm keeps its own flag without complaint")
    void t10sOwnTechnicalRealmIsFine() {
        assertTrue(problems(new AppConfig(T10.class).withTechnicalRealm()).isEmpty());
    }

    @Test
    @DisplayName("A technical realm cannot become the default one, so there is nothing to refuse")
    void technicalRealmIsNeverDefault() {
        // No check needed: AppConfig makes the state unrepresentable
        AppConfig config = new AppConfig(T12.class).withTechnicalRealm().withDefaultRealm(T10TestInstance.ID);

        assertFalse(config.isDefaultRealm());
        assertTrue(problems(config).isEmpty());
    }

    @Test
    @DisplayName("A captcha declared without its secret is refused")
    void captchaWithoutSecretIsRefused() {
        // The verifiers fail closed on a missing secret (see CaptchaVerifierFactoryTest), so this
        // realm gates its anonymous forms and then rejects every submission to them.
        List<String> found = problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.TURNSTILE, "site-key", null));

        assertEquals(1, found.size(), "Expected a single problem: " + found);
        assertTrue(found.get(0).contains("secret"), found.get(0));
    }

    @Test
    @DisplayName("Turnstile without a site key is refused, Altcha without one is not")
    void onlyTurnstileNeedsASiteKey() {
        List<String> turnstile = problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.TURNSTILE, "  ", "secret-key"));
        assertEquals(1, turnstile.size(), "Expected a single problem: " + turnstile);
        assertTrue(turnstile.get(0).contains("site"), turnstile.get(0));

        // Altcha's challenge is served by T10 itself
        assertTrue(problems(new AppConfig(T12.class)
                .withCaptcha(CaptchaProvider.ALTCHA, null, RandomText.password(Definitions.of(T12.class), 40))).isEmpty());
    }

    @Test
    @DisplayName("A password rule under the absolute floor is refused")
    void passwordMinLengthFloorIsEnforced() {
        // The realm's rule is its own
        List<String> found = problems(new AppConfig(T13.class));

        assertEquals(1, found.size(), "Expected a single problem: " + found);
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
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site-key", "   ");

        assertTrue(problems(AppContext.get().getConfig(HOST_REALM)).isEmpty(),
                "A value coming from the administration screen must never block startup");
    }

    @Test
    @DisplayName("withDeleteOldConfig() drops the stored configuration instead of inheriting it")
    void deleteOldConfigLetsTheCodeWinAgain() {
        // The trap it answers: an override is seeded at a realm's first registration and wins over
        // the code from then on, so a realm that gave up withDefaultRealm(String) stayed default and a
        // rename never took.
        AppContext.get().getRealmConfigOverrideService().setOverride(new RealmConfigOverride(
                UNREGISTERED_REALM, "Old name", true, false, true, true, 15));

        AppContext.registerRealm(new AppConfig(T12.class)
                        .withAppName("New name")
                        .withDeleteOldConfig(),
                databases, AppContext.get().getKeyService());

        AppConfig registered = AppContext.get().getConfig(UNREGISTERED_REALM);
        assertEquals("New name", registered.getAppName(), "The code's name must win");
        assertFalse(registered.isDefaultRealm(), "The persisted default flag must have disappeared");
        assertTrue(registered.isLoginAllowed(), "The persisted disabled login must have disappeared");

        RealmConfigOverride reseeded = AppContext.get().getRealmConfigOverrideService().getOverride(UNREGISTERED_REALM)
                .orElseThrow(() -> new AssertionError("A fresh override must be re-seeded"));
        assertEquals("New name", reseeded.appName(), "The setting must be rewritten from the code");
        assertFalse(reseeded.defaultRealm());

        assertFalse(registered.isDeleteOldConfig(),
                "The directive must be consumed: otherwise every registration would erase "
                        + "the admin registration that has just taken place");
    }
}
