package com.projectt48.T10.context;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Without a captcha component (T10-vaadin absent), no realm's captcha applies: a captcha nobody can
 * be shown would only lock the forms it stands in front of.
 */
@Tag("platform")
class CaptchaWithoutComponentTest extends AppContextTestBase {

    private static final String SECRET = "Altcha-secret-key-long-enough-0123456789";

    private AppContext withoutComponent;

    @BeforeEach
    void buildAContextWithNoComponent() {
        Extensions.replaceCaptcha(Optional.empty());
        withoutComponent = new AppContext(new HashMap<>(), AppContext.get().getDatabases(),
                AppContext.get().getKeyService());
    }

    @AfterEach
    void lookItUpAgain() {
        Extensions.replaceCaptcha(null);
    }

    @Test
    @DisplayName("A captcha declared in code does not apply")
    void declaredCaptchaDoesNotApply() {
        AppConfig declared = new AppConfig(T12.class).withCaptcha(CaptchaProvider.ALTCHA, null, SECRET);

        AppConfig effective = withoutComponent.resolveCaptchaConfig(declared, false);

        assertFalse(withoutComponent.hasCaptchaComponent());
        assertFalse(effective.hasCaptcha());
        assertEquals(CaptchaProvider.NONE, effective.getCaptchaProvider());
    }

    @Test
    @DisplayName("Said at startup, never refused: the realm works, without its captcha")
    void declaredCaptchaIsNotAProblem() {
        AppConfig declared = new AppConfig(T12.class).withCaptcha(CaptchaProvider.TURNSTILE, "site-key", null);

        assertTrue(RealmConfigValidator.problemsFor(withoutComponent, declared).isEmpty());
    }

    @Test
    @DisplayName("Nothing can be recorded for a captcha nobody can draw")
    void recordingIsRefused() {
        assertThrows(IllegalStateException.class,
                () -> withoutComponent.setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, null, SECRET));
        assertTrue(withoutComponent.getCaptchaConfigOverride(HOST_REALM).isEmpty());
    }

    @Test
    @DisplayName("With the component installed, the same declaration applies")
    void theComponentMakesItApply() {
        AppConfig declared = new AppConfig(T12.class).withCaptcha(CaptchaProvider.ALTCHA, null, SECRET);

        assertTrue(AppContext.get().hasCaptchaComponent());
        assertTrue(AppContext.get().resolveCaptchaConfig(declared, false).hasCaptcha());
    }
}
