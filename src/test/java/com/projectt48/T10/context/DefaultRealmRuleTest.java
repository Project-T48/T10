package com.projectt48.T10.context;

import com.projectt48.T10.api.Uploads;
import com.projectt48.T10.db.InstallationActions;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.enums.DefaultRealmRefusal;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.realm.T13;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.service.DefaultRealmService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.T10TestInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The default realm changes only at a start, only from the default realm, never through a realm
 * whose code is redone at every start — and what belongs to the whole installation follows it.
 * Each fresh AppContext below is one start of T10 on the same databases.
 */
@Tag("platform")
class DefaultRealmRuleTest extends AppContextTestBase {

    private static final String DECLARED = "T12";
    private static final String OTHER = "T13";

    @AfterEach
    void forgetWhatTheseTestsWrote() {
        new DefaultRealmService(databases.configuration()).forget();
        AppContext.get().getRealmConfigOverrideService().removeOverride(DECLARED);
        AppContext.get().getRealmConfigOverrideService().removeOverride(OTHER);
        TransferLimit.forget(DECLARED);
        TransferLimit.forget(HOST_REALM);
    }

    /** One start: the declared default realm, then the other one, as a host registers them. */
    private static AppContext start(boolean declaredResets, boolean otherResets) {
        AppConfig declared = new AppConfig(T12.class).withAppName("Declared").withDefaultRealm(T10TestInstance.ID);
        AppConfig other = new AppConfig(T13.class).withAppName("Other");
        Map<String, AppConfig> configs = new LinkedHashMap<>();
        configs.put(DECLARED, declaredResets ? declared.withDeleteOldConfig() : declared);
        configs.put(OTHER, otherResets ? other.withDeleteOldConfig() : other);
        AppContext context = new AppContext(configs, databases, AppContext.get().getKeyService());
        context.applyStoredSettings();
        return context;
    }

    @Test
    @DisplayName("A chosen default realm waits for the next start, then holds start after start")
    void choiceAppliesAtTheNextStart() {
        AppContext running = start(false, false);
        running.chooseDefaultRealmAtNextStart(DECLARED, OTHER);

        assertEquals(DECLARED, running.getDefaultRealmId(), "Never while T10 runs");
        assertEquals(Optional.of(OTHER), running.pendingDefaultRealm());
        assertTrue(running.ownsGlobalSettings(DECLARED));

        AppContext restarted = start(false, false);
        assertEquals(OTHER, restarted.getDefaultRealmId());
        assertTrue(restarted.pendingDefaultRealm().isEmpty(), "Applied, no longer waiting");
        assertTrue(restarted.ownsGlobalSettings(OTHER));
        assertFalse(restarted.ownsGlobalSettings(DECLARED), "The installation follows the default realm");

        assertEquals(OTHER, start(false, false).getDefaultRealmId(), "Kept at the following starts");

        // Back to the declared one, the same way.
        restarted.chooseDefaultRealmAtNextStart(OTHER, DECLARED);
        assertEquals(DECLARED, start(false, false).getDefaultRealmId());
    }

    @Test
    @DisplayName("A pending choice is cancelled, and choosing the current default realm cancels it too")
    void pendingChoiceIsCancelled() {
        AppContext running = start(false, false);
        running.chooseDefaultRealmAtNextStart(DECLARED, OTHER);
        running.cancelPendingDefaultRealm(DECLARED);
        assertTrue(running.pendingDefaultRealm().isEmpty());

        running.chooseDefaultRealmAtNextStart(DECLARED, OTHER);
        running.chooseDefaultRealmAtNextStart(DECLARED, DECLARED);
        assertTrue(running.pendingDefaultRealm().isEmpty());
        assertEquals(DECLARED, start(false, false).getDefaultRealmId());
    }

    @Test
    @DisplayName("Only the default realm changes the default realm")
    void onlyFromTheDefaultRealm() {
        AppContext running = start(false, false);

        assertEquals(Optional.of(DefaultRealmRefusal.NOT_FROM_DEFAULT_REALM), running.defaultRealmRefusal(OTHER));
        GlobalSettingRefusedException refused = assertThrows(GlobalSettingRefusedException.class,
                () -> running.chooseDefaultRealmAtNextStart(OTHER, OTHER));
        assertEquals(OTHER, refused.getRealmId());
        assertEquals(DECLARED, refused.getDefaultRealmId());
        assertThrows(GlobalSettingRefusedException.class, () -> running.cancelPendingDefaultRealm(OTHER));
        assertTrue(running.pendingDefaultRealm().isEmpty());
    }

    @Test
    @DisplayName("A declared default realm redone at every start turns the change off, and drops an earlier choice")
    void declaredDefaultResettingTurnsTheChangeOff() {
        new DefaultRealmService(databases.configuration()).choose(OTHER);

        AppContext running = start(true, false);

        assertEquals(DECLARED, running.getDefaultRealmId(), "Its code decides at every start");
        assertEquals(Optional.of(DefaultRealmRefusal.DEFAULT_RESETS_AT_START), running.defaultRealmRefusal(DECLARED));
        assertThrows(IllegalStateException.class, () -> running.chooseDefaultRealmAtNextStart(DECLARED, OTHER));
        assertTrue(new DefaultRealmService(databases.configuration()).takePending().isEmpty(),
                "The earlier choice is forgotten, not left to surprise a later start");
    }

    @Test
    @DisplayName("A realm redone at every start cannot become the default realm — nor the technical realm")
    void resettingTargetIsRefused() {
        AppContext running = start(false, true);

        assertTrue(running.isResetAtStart(OTHER));
        assertFalse(running.isResetAtStart(DECLARED));
        assertEquals(Optional.of(DefaultRealmRefusal.TARGET_RESETS_AT_START), running.refusalAsDefault(OTHER));
        assertEquals(List.of(DECLARED), running.defaultRealmCandidates());
        assertThrows(IllegalStateException.class, () -> running.chooseDefaultRealmAtNextStart(DECLARED, OTHER));

        assertEquals(Optional.of(DefaultRealmRefusal.NOT_ELIGIBLE), running.refusalAsDefault("unknown"));
    }

    @Test
    @DisplayName("Never no default realm: a choice that no longer holds gives way to the declared one")
    void staleChoiceFallsBackToTheDeclaredRealm() {
        start(false, false).chooseDefaultRealmAtNextStart(DECLARED, OTHER);

        // At the next start, the chosen realm is now redone at every start.
        assertEquals(DECLARED, start(false, true).getDefaultRealmId());
    }

    @Test
    @DisplayName("The databases are acted on from the default realm only")
    void installationActionsAreGuarded() {
        assertThrows(GlobalSettingRefusedException.class,
                () -> InstallationActions.setLostSecretRepair(SECOND_HOST_REALM, true));
        assertThrows(GlobalSettingRefusedException.class,
                () -> InstallationActions.forgetLeftDatabase(SECOND_HOST_REALM, "none"));
        assertThrows(GlobalSettingRefusedException.class, () -> InstallationActions.openImport(null));
        assertTrue(AppContext.get().ownsGlobalSettings(HOST_REALM));
    }

    @Test
    @DisplayName("Each realm has its upload bound; the default realm's bounds the database transfers")
    void uploadBoundPerRealm() {
        Uploads.setMaxBytes(HOST_REALM, 2 * Uploads.MIN_BYTES);
        Uploads.setMaxBytes(TECHNICAL_REALM, 3 * Uploads.MIN_BYTES);
        try {
            assertEquals(2 * Uploads.MIN_BYTES, Uploads.maxBytes(HOST_REALM));
            assertEquals(3 * Uploads.MIN_BYTES, Uploads.maxBytes(TECHNICAL_REALM));
            assertEquals(2 * Uploads.MIN_BYTES, TransferLimit.maxBytes(), "The default realm's bound");
            assertEquals(Uploads.DEFAULT_BYTES, Uploads.maxBytes(SECOND_HOST_REALM), "Nothing chosen there");

            assertThrows(IllegalArgumentException.class, () -> Uploads.setMaxBytes(HOST_REALM, Uploads.MIN_BYTES - 1));
            assertThrows(IllegalArgumentException.class, () -> Uploads.setMaxBytes("unknown", Uploads.MIN_BYTES));
        } finally {
            TransferLimit.forget(TECHNICAL_REALM);
        }
        TransferLimit.forget(HOST_REALM);
        assertEquals(Uploads.DEFAULT_BYTES, Uploads.maxBytes(HOST_REALM), "Forgotten, the default again");
    }
}
