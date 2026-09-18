package com.projectt48.T10.records;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T11;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AppConfig is immutable: every {@code withX()} rebuilds the whole object through one private
 * constructor, so adding a field means threading it through ~10 call sites by hand. Forgetting one
 * silently resets that field to its default the next time an unrelated {@code withX()} is called —
 * a realm quietly losing its captcha secret, or the technical-realm marker that keeps T10's
 * internal realm out of the admin panel and away from the admin bootstrap.
 * <p>
 * {@link #everyWitherPreservesEveryOtherField()} is the guard: it applies each wither in turn to a
 * fully-populated config and asserts nothing else moved.
 */
class AppConfigTest {

    /** A config with every field set to a non-default value, so any reset is visible. */
    private static AppConfig fullyPopulated() {
        return new AppConfig(T11.class).withAppName("Mon Application").withDarkTheme(true)
                .withTranslationFiles(Map.of("custom", "/tmp/custom.properties"))
                .withSelfRegistrationDisabled()
                .withLoginDisabled()
                .withDefaultRealm()
                .withCaptcha(CaptchaProvider.TURNSTILE, "site-key", "secret-key")
                // Not technical: that marker forces three other fields (see
                // technicalRealmCarriesItsOwnRestrictions), which would make every other wither
                // below impossible to observe.
                .withAdminEmail("admin@mon-entreprise.example")
                .withSessionTimeout(SessionTimeout.FIVE_MINUTES)
                .withDeleteOldConfig();
    }

    @Test
    @DisplayName("Every wither preserves every field it is not meant to change")
    void everyWitherPreservesEveryOtherField() {
        AppConfig base = fullyPopulated();

        // Each entry: the wither, and the single field it is allowed to change.
        record Case(String name, UnaryOperator<AppConfig> wither, String mutates) {
        }
        List<Case> cases = List.of(
                new Case("withTranslationFiles", c -> c.withTranslationFiles(Map.of("x", "y")), "translationFiles"),
                new Case("withSelfRegistrationDisabled", AppConfig::withSelfRegistrationDisabled, "selfRegistration"),
                new Case("withSelfRegistrationEnabled", AppConfig::withSelfRegistrationEnabled, "selfRegistration"),
                new Case("withLoginDisabled", AppConfig::withLoginDisabled, "login"),
                new Case("withLoginEnabled", AppConfig::withLoginEnabled, "login"),
                new Case("withDefaultRealm", AppConfig::withDefaultRealm, "defaultRealm"),
                new Case("withDefaultRealmCleared", AppConfig::withDefaultRealmCleared, "defaultRealm"),
                new Case("withAppName", c -> c.withAppName("Autre Nom"), "appName"),
                new Case("withDarkTheme", c -> c.withDarkTheme(false), "darkTheme"),
                new Case("withCaptcha", c -> c.withCaptcha(CaptchaProvider.ALTCHA, "s2", "k2"), "captcha"),
                // withTechnicalRealm is deliberately absent: it is the one wither that changes
                // more than its own field, by design — see technicalRealmCarriesItsOwnRestrictions.

                new Case("withAdminEmail", c -> c.withAdminEmail("autre@example.com"), "adminEmail"),
                new Case("withSessionTimeout", c -> c.withSessionTimeout(SessionTimeout.SIXTY_MINUTES), "sessionTimeout"),
                new Case("withDeleteOldConfig", AppConfig::withDeleteOldConfig, "deleteOldConfig"),
                new Case("withDeleteOldConfigCleared", AppConfig::withDeleteOldConfigCleared, "deleteOldConfig"));

        for (Case testCase : cases) {
            AppConfig result = testCase.wither().apply(base);
            String where = testCase.name() + " ne doit pas altérer ";

            assertEquals(base.getRealmClass(), result.getRealmClass(), where + "realmClass");
            assertEquals(base.getRealmId(), result.getRealmId(), where + "realmId");

            if (!testCase.mutates().equals("appName")) {
                assertEquals(base.getAppName(), result.getAppName(), where + "appName");
            }
            if (!testCase.mutates().equals("darkTheme")) {
                assertEquals(base.isDarkTheme(), result.isDarkTheme(), where + "darkTheme");
            }
            if (!testCase.mutates().equals("translationFiles")) {
                assertEquals(base.getTranslationFiles(), result.getTranslationFiles(), where + "translationFiles");
            }
            if (!testCase.mutates().equals("selfRegistration")) {
                assertEquals(base.isSelfRegistrationAllowed(), result.isSelfRegistrationAllowed(), where + "selfRegistration");
            }
            if (!testCase.mutates().equals("login")) {
                assertEquals(base.isLoginAllowed(), result.isLoginAllowed(), where + "loginDisabled");
            }
            if (!testCase.mutates().equals("defaultRealm")) {
                assertEquals(base.isDefaultRealm(), result.isDefaultRealm(), where + "defaultRealm");
            }
            if (!testCase.mutates().equals("captcha")) {
                assertEquals(base.getCaptchaProvider(), result.getCaptchaProvider(), where + "captchaProvider");
                assertEquals(base.getCaptchaSiteKey(), result.getCaptchaSiteKey(), where + "captchaSiteKey");
                assertEquals(base.getCaptchaSecretKey(), result.getCaptchaSecretKey(), where + "captchaSecretKey");
            }
            if (!testCase.mutates().equals("technicalRealm")) {
                // The one that would silently reintroduce the ghost realm's admin account.
                assertEquals(base.isTechnicalRealm(), result.isTechnicalRealm(), where + "technicalRealm");
            }
            if (!testCase.mutates().equals("adminEmail")) {
                // Losing it would silently send the realm back to its derived per-realm address,
                // splitting a shared administrator into one identity per realm.
                assertEquals(base.getAdminEmail(), result.getAdminEmail(), where + "adminEmail");
            }
            if (!testCase.mutates().equals("sessionTimeout")) {
                // Losing it would silently hand a realm the default thirty minutes — the kind of
                // regression that only shows up as sessions outliving the policy the admin set.
                assertEquals(base.getSessionTimeout(), result.getSessionTimeout(), where + "sessionTimeout");
            }
            if (!testCase.mutates().equals("deleteOldConfig")) {
                // Losing it hands the realm straight back to its stored configuration, which is
                // the exact complaint this directive answers: the wither appears to do nothing.
                assertEquals(base.isDeleteOldConfig(), result.isDeleteOldConfig(), where + "deleteOldConfig");
            }
        }
    }

    @Test
    @DisplayName("A technical realm carries its own three restrictions, whatever the caller asks")
    void technicalRealmCarriesItsOwnRestrictions() {
        // The marker means "this realm owns no accounts". Leaving the three consequences to the
        // caller allowed the contradiction: a realm marked technical with login still open accepts
        // credentials and has no administrator.
        AppConfig technical = new AppConfig(T11.class)
                .withSelfRegistrationEnabled()
                .withLoginEnabled()
                .withDefaultRealm()
                .withTechnicalRealm();

        assertFalse(technical.isSelfRegistrationAllowed(), "aucune création de compte");
        assertFalse(technical.isLoginAllowed(), "aucune connexion");
        assertFalse(technical.isDefaultRealm(), "jamais le realm par défaut");
    }

    @Test
    @DisplayName("Nothing applied afterwards can reopen what the marker closed")
    void restrictionsSurviveLaterWithers() {
        // The order of the withers must not decide, and neither must a persisted admin override —
        // mergeRealmOverride rebuilds a config through these very withers.
        AppConfig technical = new AppConfig(T11.class).withTechnicalRealm()
                .withLoginEnabled()
                .withSelfRegistrationEnabled()
                .withDefaultRealm()
                .withAppName("Console");

        assertFalse(technical.isSelfRegistrationAllowed());
        assertFalse(technical.isLoginAllowed());
        assertFalse(technical.isDefaultRealm());
        assertTrue(technical.isTechnicalRealm());
        assertEquals("Console", technical.getAppName(), "le reste de la configuration reste libre");
    }

    @Test
    @DisplayName("The default-realm placeholder cannot be declared as a realm")
    void defaultRealmPlaceholderIsRefused() {
        // Given an AppConfig of its own, "the default realm" would become one more realm, and a page
        // naming none could resolve to that empty shell.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new AppConfig(DefaultRealm.class));

        assertTrue(refused.getMessage().contains("DefaultRealm"), refused.getMessage());
    }

    @Test
    @DisplayName("The admin address is normalized, so one address means one identity")
    void adminEmailIsNormalized() {
        // confUser keys the global identity on a normalized email. If AppConfig kept the raw
        // casing, "Admin@Example.com" on one realm and "admin@example.com" on another would look
        // like two different administrators — the exact split this field exists to avoid.
        AppConfig config = new AppConfig(T11.class).withAppName("App").withAdminEmail("  Admin@Example.COM  ");

        assertEquals("admin@example.com", config.getAdminEmail());
    }

    @Test
    @DisplayName("No configured admin address means none, so the per-realm default applies")
    void adminEmailIsNullWhenUnset() {
        assertNull(new AppConfig(T11.class).withAppName("App").getAdminEmail());
        assertNull(new AppConfig(T11.class).withAppName("App").withAdminEmail("   ").getAdminEmail(),
                "Une adresse vide doit compter comme non configurée, pas comme une adresse vide");
    }

    @Test
    @DisplayName("Withers return a new instance rather than mutating in place")
    void withersAreImmutable() {
        AppConfig base = new AppConfig(T11.class).withAppName("Base");
        AppConfig renamed = base.withAppName("Renommé");

        assertNotSame(base, renamed);
        assertEquals("Base", base.getAppName(), "L'instance d'origine ne doit pas être modifiée");
        assertEquals("Renommé", renamed.getAppName());
    }

    @Test
    @DisplayName("Defaults are the permissive-but-safe ones")
    void defaultsAreAsDocumented() {
        AppConfig config = new AppConfig(T11.class).withAppName("App");

        assertTrue(config.isSelfRegistrationAllowed(), "L'inscription est ouverte par défaut");
        assertTrue(config.isLoginAllowed(), "La connexion est ouverte par défaut");
        assertFalse(config.isDefaultRealm(), "Le realm par défaut doit être déclaré explicitement");
        assertFalse(config.isTechnicalRealm(), "Un realm hôte n'est jamais technique par défaut");
        assertEquals(CaptchaProvider.NONE, config.getCaptchaProvider(),
                "Sans withCaptcha(), aucun captcha ne doit être exigé");
    }

    @Test
    @DisplayName("Enable/disable withers are true inverses")
    void enableDisablePairsAreInverses() {
        AppConfig base = new AppConfig(T11.class).withAppName("App");

        assertFalse(base.withSelfRegistrationDisabled().isSelfRegistrationAllowed());
        assertTrue(base.withSelfRegistrationDisabled().withSelfRegistrationEnabled().isSelfRegistrationAllowed());

        assertFalse(base.withLoginDisabled().isLoginAllowed());
        assertTrue(base.withLoginDisabled().withLoginEnabled().isLoginAllowed());

        assertTrue(base.withDefaultRealm().isDefaultRealm());
        assertFalse(base.withDefaultRealm().withDefaultRealmCleared().isDefaultRealm());
    }

    @Test
    @DisplayName("A blank app name falls back instead of yielding an unnamed realm")
    void blankAppNameFallsBack() {
        assertEquals("T10", new AppConfig(T11.class).withAppName("  ").getAppName());
        assertEquals("T10", new AppConfig(T11.class).getAppName());
    }

    @Test
    @DisplayName("The translation-files map is defensively copied")
    void translationFilesAreDefensivelyCopied() {
        Map<String, String> mutable = new java.util.HashMap<>();
        mutable.put("a", "1");
        AppConfig config = new AppConfig(T11.class).withAppName("App").withTranslationFiles(mutable);

        mutable.put("b", "2"); // mutation après coup

        assertEquals(1, config.getTranslationFiles().size(),
                "AppConfig ne doit pas refléter une mutation externe de la map fournie");
    }
}
