package com.projectt48.T10.records;

import com.projectt48.T10.testing.T10TestInstance;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T11;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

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
 * constructor, so adding a field means threading it through ~10 call sites by hand.
 */
@Tag("platform")
class AppConfigTest {

    /** A config with every field set to a non-default value, so any reset is visible. */
    private static AppConfig fullyPopulated() {
        return new AppConfig(T11.class).withAppName("Mon Application").withDarkTheme(true)
                .withTranslationFiles(Map.of("custom", "/tmp/custom.properties"))
                .withSelfRegistrationDisabled()
                .withLoginDisabled()
                .withDefaultRealm(T10TestInstance.ID)
                .withCaptcha(CaptchaProvider.TURNSTILE, "site-key", "secret-key")
                // Not technical: that marker forces three other fields (see
                // technicalRealmCarriesItsOwnRestrictions), which would make every other wither
                // below impossible to observe.
                .withAdminEmail("admin@mon-entreprise.example")
                .withSessionTimeout(SessionTimeout.FIVE_MINUTES)
                .withOtpAlgorithm(OtpAlgorithm.SHA256)
                .withSessionKeptOnRestart(true)
                .withConfigId("v1");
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
                new Case("withDefaultRealm", c -> c.withDefaultRealm(T10TestInstance.ID), "defaultRealm"),
                new Case("withAppName", c -> c.withAppName("Other Name"), "appName"),
                new Case("withDisplay", c -> c.withDisplay(new RealmDisplay(true, "PINK")), "display"),
                new Case("withDarkTheme", c -> c.withDarkTheme(false), "darkTheme"),
                new Case("withCaptcha", c -> c.withCaptcha(CaptchaProvider.ALTCHA, "s2", "k2"), "captcha"),
                // withTechnicalRealm is deliberately absent: it is the one wither that changes more
                // than its own field, by design

                new Case("withAdminEmail", c -> c.withAdminEmail("autre@example.com"), "adminEmail"),
                new Case("withSessionTimeout", c -> c.withSessionTimeout(SessionTimeout.SIXTY_MINUTES), "sessionTimeout"),
                new Case("withOtpAlgorithm", c -> c.withOtpAlgorithm(OtpAlgorithm.SHA512), "otpAlgorithm"),
                new Case("withSessionKeptOnRestart", c -> c.withSessionKeptOnRestart(false), "sessionKeptOnRestart"),
                new Case("withConfigId", c -> c.withConfigId("v2"), "configId"));

        for (Case testCase : cases) {
            AppConfig result = testCase.wither().apply(base);
            String where = testCase.name() + " must not alter ";

            assertEquals(base.getRealmClass(), result.getRealmClass(), where + "realmClass");
            assertEquals(base.getRealmId(), result.getRealmId(), where + "realmId");

            if (!testCase.mutates().equals("appName")) {
                assertEquals(base.getAppName(), result.getAppName(), where + "appName");
            }
            if (!testCase.mutates().equals("darkTheme")) {
                assertEquals(base.isDarkTheme(), result.isDarkTheme(), where + "darkTheme");
            }
            if (!testCase.mutates().equals("display")) {
                assertEquals(base.getDisplay(), result.getDisplay(), where + "display");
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
            assertEquals(base.getInstance(), result.getInstance(), where + "instance");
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
                // Losing it would silently hand a realm the default thirty minutes
                assertEquals(base.getSessionTimeout(), result.getSessionTimeout(), where + "sessionTimeout");
            }
            if (!testCase.mutates().equals("otpAlgorithm")) {
                assertEquals(base.getOtpAlgorithm(), result.getOtpAlgorithm(), where + "otpAlgorithm");
            }
            if (!testCase.mutates().equals("sessionKeptOnRestart")) {
                assertEquals(base.isSessionKeptOnRestart(), result.isSessionKeptOnRestart(), where + "sessionKeptOnRestart");
            }
            if (!testCase.mutates().equals("configId")) {
                // Losing it would apply the class's values again, or never.
                assertEquals(base.getConfigId(), result.getConfigId(), where + "configId");
            }
        }
    }

    @Test
    @DisplayName("A technical realm carries its own three restrictions, whatever the caller asks")
    void technicalRealmCarriesItsOwnRestrictions() {
        // The marker means "this realm owns no accounts".
        AppConfig technical = new AppConfig(T11.class)
                .withSelfRegistrationEnabled()
                .withLoginEnabled()
                .withDefaultRealm(T10TestInstance.ID)
                .withTechnicalRealm();

        assertFalse(technical.isSelfRegistrationAllowed(), "no account creation");
        assertFalse(technical.isLoginAllowed(), "no login");
        assertFalse(technical.isDefaultRealm(), "never the default realm");
    }

    @Test
    @DisplayName("Nothing applied afterwards can reopen what the marker closed")
    void restrictionsSurviveLaterWithers() {
        // The order of the withers must not decide, and neither must a persisted admin override
        AppConfig technical = new AppConfig(T11.class).withTechnicalRealm()
                .withLoginEnabled()
                .withSelfRegistrationEnabled()
                .withDefaultRealm(T10TestInstance.ID)
                .withAppName("Console");

        assertFalse(technical.isSelfRegistrationAllowed());
        assertFalse(technical.isLoginAllowed());
        assertFalse(technical.isDefaultRealm());
        assertTrue(technical.isTechnicalRealm());
        assertEquals("Console", technical.getAppName(), "the rest of the configuration stays free");
    }

    @Test
    @DisplayName("The default-realm placeholder cannot be declared as a realm")
    void defaultRealmPlaceholderIsRefused() {
        // Given an AppConfig of its own, "the default realm" would become one more realm, and a
        // page naming none could resolve to that empty shell.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new AppConfig(DefaultRealm.class));

        assertTrue(refused.getMessage().contains("DefaultRealm"), refused.getMessage());
    }

    @Test
    @DisplayName("The admin address is normalized, so one address means one identity")
    void adminEmailIsNormalized() {
        // confUser keys the global identity on a normalized email.
        AppConfig config = new AppConfig(T11.class).withAppName("App").withAdminEmail("  Admin@Example.COM  ");

        assertEquals("admin@example.com", config.getAdminEmail());
    }

    @Test
    @DisplayName("No configured admin address means none, so the per-realm default applies")
    void adminEmailIsNullWhenUnset() {
        assertNull(new AppConfig(T11.class).withAppName("App").getAdminEmail());
        assertNull(new AppConfig(T11.class).withAppName("App").withAdminEmail("   ").getAdminEmail(),
                "An empty address must count as not configured, not as an empty address");
    }

    @Test
    @DisplayName("Withers return a new instance rather than mutating in place")
    void withersAreImmutable() {
        AppConfig base = new AppConfig(T11.class).withAppName("Base");
        AppConfig renamed = base.withAppName("Renamed");

        assertNotSame(base, renamed);
        assertEquals("Base", base.getAppName(), "The original instance must not be modified");
        assertEquals("Renamed", renamed.getAppName());
    }

    @Test
    @DisplayName("Defaults are the permissive-but-safe ones")
    void defaultsAreAsDocumented() {
        AppConfig config = new AppConfig(T11.class).withAppName("App");

        assertTrue(config.isSelfRegistrationAllowed(), "Registration is open by default");
        assertTrue(config.isLoginAllowed(), "Login is open by default");
        assertFalse(config.isDefaultRealm(), "The default realm must be declared explicitly");
        assertFalse(config.isTechnicalRealm(), "A host realm is never technical by default");
        assertEquals(CaptchaProvider.NONE, config.getCaptchaProvider(),
                "Without withCaptcha(), no captcha must be required");
    }

    @Test
    @DisplayName("Enable/disable withers are true inverses")
    void enableDisablePairsAreInverses() {
        AppConfig base = new AppConfig(T11.class).withAppName("App");

        assertFalse(base.withSelfRegistrationDisabled().isSelfRegistrationAllowed());
        assertTrue(base.withSelfRegistrationDisabled().withSelfRegistrationEnabled().isSelfRegistrationAllowed());

        assertFalse(base.withLoginDisabled().isLoginAllowed());
        assertTrue(base.withLoginDisabled().withLoginEnabled().isLoginAllowed());

        assertTrue(base.withDefaultRealm(T10TestInstance.ID).isDefaultRealm());
    }

    @Test
    @DisplayName("The default realm carries the instance: refused at the call when null, blank or not an instance id")
    void defaultRealmCarriesTheInstance() {
        AppConfig base = new AppConfig(T11.class).withAppName("App");

        assertEquals("shop2", base.withDefaultRealm("shop2").getInstance());
        assertNull(base.getInstance());
        for (String refused : new String[]{null, "", "  ", "Shop", "2shop", "shop-2", "abcdefghijklmnopq", "db"}) {
            assertThrows(IllegalArgumentException.class, () -> base.withDefaultRealm(refused), String.valueOf(refused));
        }
        assertEquals("abcdefghijklmnop", base.withDefaultRealm("abcdefghijklmnop").getInstance(), "16 characters");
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

        mutable.put("b", "2"); // mutation after the fact

        assertEquals(1, config.getTranslationFiles().size(),
                "AppConfig must not reflect an external mutation of the supplied map");
    }
}
