package com.projectt48.T10.context;

import com.google.gson.Gson;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.records.AppConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The copy of each realm T10 keeps in the JVM's system properties, for a Quarkus dev-mode reload to
 * rebuild the realms from. System properties are readable by any code in the JVM and published by its
 * management interface: that copy carried the captcha secret in clear.
 */
class RealmConfigPersistenceTest {

    private static final String SECRET = "secret-altcha-en-clair";

    @Test
    @DisplayName("The persisted copy never carries the captcha secret in clear, and gives it back whole")
    void persistedCopyHidesTheSecret() {
        AppConfig config = new AppConfig(T12.class).withCaptcha(CaptchaProvider.ALTCHA, null, SECRET);

        AppConfig sealed = AppLifecycleObserver.sealed(config);
        AppConfig restored = AppLifecycleObserver.unsealed(new Gson().fromJson(new Gson().toJson(sealed), AppConfig.class));

        assertFalse(new Gson().toJson(sealed).contains(SECRET), "Le secret ne doit pas apparaître dans la copie");
        assertEquals(SECRET, restored.getCaptchaSecretKey());
        assertEquals(CaptchaProvider.ALTCHA, restored.getCaptchaProvider());
    }

    @Test
    @DisplayName("A realm without a captcha secret is persisted as it is")
    void configWithoutSecretIsUntouched() {
        AppConfig config = new AppConfig(T12.class);

        assertSame(config, AppLifecycleObserver.sealed(config));
        assertSame(config, AppLifecycleObserver.unsealed(config));
    }

    @Test
    @DisplayName("Sealing a copy already sealed leaves it as it is")
    void sealingIsIdempotent() {
        AppConfig sealed = AppLifecycleObserver.sealed(new AppConfig(T12.class).withCaptcha(CaptchaProvider.ALTCHA, null, SECRET));

        assertSame(sealed, AppLifecycleObserver.sealed(sealed));
        assertEquals(SECRET, AppLifecycleObserver.unsealed(sealed).getCaptchaSecretKey());
    }
}
