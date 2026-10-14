package com.projectt48.T10.context;

import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.realm.T19;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which realms REST clients reach: the realm's code brings it once (RestSupport#restCapable), T10's
 * screen decides afterwards — a restart does not put the code's value back.
 */
class RestAccessTest extends AppContextTestBase {

    private static final String REST_REALM = "T19";

    @BeforeAll
    static void registerRestRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(REST_REALM)) {
                AppContext.registerRealm(new AppConfig(T19.class), AppContext.get().getDatabases(),
                        AppContext.get().getKeyService());
            }
        }
    }

    @Test
    @DisplayName("A realm's code opens it to REST; a realm declaring nothing stays closed")
    void codeBringsTheOpening() {
        assertTrue(Realms.isRestOpen(REST_REALM));
        assertFalse(Realms.isRestOpen(HOST_REALM));
    }

    @Test
    @DisplayName("Closed from the screen, a realm stays closed when its code registers it again")
    void storedValuePrevails() {
        Realms.setRestOpen(REST_REALM, false);
        try {
            // What a restart does: the code registers the realm again.
            AppContext.get().registerAppConfig(new AppConfig(T19.class));
            assertFalse(Realms.isRestOpen(REST_REALM));
        } finally {
            Realms.setRestOpen(REST_REALM, true);
        }
    }

    @Test
    @DisplayName("Reset from the screen, the realm's code decides again")
    void resetGivesItBackToTheCode() {
        Realms.setRestOpen(REST_REALM, false);
        Realms.resetRealmConfigOverride(REST_REALM);

        assertTrue(Realms.isRestOpen(REST_REALM));
    }

    @Test
    @DisplayName("The technical realm is never reached by REST, and cannot be opened to it")
    void technicalRealmNever() {
        assertFalse(Realms.isRestOpen(TECHNICAL_REALM));
        assertThrows(IllegalArgumentException.class, () -> Realms.setRestOpen(TECHNICAL_REALM, true));
    }

    @Test
    @DisplayName("The pages of the browser steps are the code's, as declared")
    void pagesAreTheCodes() {
        assertEquals(Map.of(HandOffStep.PASSKEY, "/t10-code"), Realms.handOffPages(REST_REALM));
        assertTrue(Realms.handOffPages(HOST_REALM).isEmpty());
    }
}
