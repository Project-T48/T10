package com.projectt48.T10.context;

import com.projectt48.T10.api.RealmRegisterTesting;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.ConfigOrigin;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.realm.T20;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConfigChange;
import com.projectt48.T10.records.ConfigHistoryEntry;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The realm's class seeds its values at its first start; a configId never applied to the realm in
 * this instance imposes them again, once, recorded in the configuration history with the fields it
 * changed. Each fresh AppContext below is one start of T10 on the same databases.
 */
@Tag("platform")
class ConfigIdTest extends AppContextTestBase {

    private static final String REALM = "T20";

    @AfterEach
    void forgetWhatTheseTestsWrote() {
        AppContext.get().getRealmConfigOverrideService().removeOverride(REALM);
        RealmRegisterTesting.application(null);
    }

    /** One start of T10 with the realm T20, under this configId. */
    private static AppContext start(String configId) {
        AppConfig declared = new AppConfig(T20.class);
        AppContext context = new AppContext(Map.of(REALM, configId == null ? declared : declared.withConfigId(configId)),
                databases, AppContext.get().getKeyService());
        context.applyStoredSettings();
        return context;
    }

    /** An administrator renames the realm on its screen. */
    private static void renameOnScreen(AppContext context, String name) {
        AppConfig current = context.getConfig(REALM);
        context.setRealmConfigOverride(REALM, name, current.isDarkTheme(), current.isSelfRegistrationAllowed(),
                !current.isLoginAllowed(), current.getSessionTimeout());
    }

    private static List<ConfigHistoryEntry> history() {
        return AppContext.get().getConfigHistoryService().history(REALM);
    }

    @Test
    @DisplayName("The realm's class carries what it starts with")
    void theClassCarriesItsValues() {
        AppConfig declared = new AppConfig(T20.class);

        assertEquals("Vingt", declared.getAppName());
        assertTrue(declared.isDarkTheme());
        assertFalse(declared.isSelfRegistrationAllowed());
        assertEquals(SessionTimeout.FIVE_MINUTES, declared.getSessionTimeout());
        assertNull(declared.getConfigId(), "Nothing imposed unless the class says so");
        assertNull(declared.getInstance(), "Not the default realm");
    }

    @Test
    @DisplayName("A blank configId is refused")
    void blankConfigIdIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AppConfig(T20.class).withConfigId("  "));
    }

    @Test
    @DisplayName("The first start records the values in force, without configId")
    void firstStartIsRecorded() {
        start(null);

        ConfigHistoryEntry first = history().getLast();
        assertEquals(ConfigOrigin.CODE, first.origin());
        assertNull(first.configId());
        assertTrue(first.changes().stream().allMatch(change -> change.before() == null),
                "Nothing before the first start");
        assertTrue(first.changes().stream().anyMatch(change -> change.field().equals("sessionTimeout")));
    }

    @Test
    @DisplayName("A configId never applied replaces the stored values once, recorded with the fields it changed")
    void newConfigIdAppliesOnce() {
        String configId = "v-" + UUID.randomUUID();
        renameOnScreen(start(null), "Renamed on screen");
        assertEquals("Renamed on screen", start(null).getConfig(REALM).getAppName(), "Without configId, stored prevails");

        RealmRegisterTesting.application("essai");
        assertEquals("Vingt", start(configId).getConfig(REALM).getAppName(), "The class's value, imposed");

        ConfigHistoryEntry applied = history().getFirst();
        assertEquals(ConfigOrigin.CODE, applied.origin());
        assertEquals(configId, applied.configId());
        assertEquals("essai", applied.application());
        assertEquals(List.of(ConfigChange.of("appName", "Renamed on screen", "Vingt")), applied.changes());

        renameOnScreen(start(configId), "Renamed again");
        assertEquals("Renamed again", start(configId).getConfig(REALM).getAppName(), "Applied once, never again");
        assertEquals(1, history().stream().filter(entry -> configId.equals(entry.configId())).count());
    }

    @Test
    @DisplayName("An earlier configId is never applied again")
    void earlierConfigIdIsNotReapplied() {
        String earlier = "v-" + UUID.randomUUID();
        start(earlier);
        start("v-" + UUID.randomUUID());
        renameOnScreen(start(null), "Kept");

        assertEquals("Kept", start(earlier).getConfig(REALM).getAppName());
    }

    @Test
    @DisplayName("A change made on a screen is recorded in the history, with the account or the code that made it")
    void screenChangeIsRecorded() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(REALM)) {
                AppContext.registerRealm(new AppConfig(T20.class), databases, AppContext.get().getKeyService());
            }
        }
        renameOnScreen(AppContext.get(), "Before");
        long since = System.currentTimeMillis();
        AppConfig current = AppContext.get().getConfig(REALM);

        Realms.setRealmConfigOverride(REALM, "After", current.isDarkTheme(), current.isSelfRegistrationAllowed(),
                !current.isLoginAllowed(), current.getSessionTimeout());

        ConfigHistoryEntry recorded = history().getFirst();
        assertTrue(recorded.changedAt() >= since);
        assertEquals(ConfigOrigin.ADMIN, recorded.origin());
        assertEquals(AdminAuditLogger.CODE, recorded.actor(), "No request: the code acted");
        assertEquals(List.of(ConfigChange.of("appName", "Before", "After")), recorded.changes());
    }
}
