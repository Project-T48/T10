package com.projectt48.T10.context;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.realm.T16;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RealmConfigOverride;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registration validation set from the DevCenter rather than declared in code: it takes effect at
 * once, for the registrations filed from then on.
 */
@Tag("registration")
class AccountVerificationSettingTest extends AppContextTestBase {

    private static final String REALM = "T16";
    private static final String PASSWORD = "MotDePasse2024!";

    @BeforeAll
    static void ownRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(REALM)) {
                // A configId never applied: every run starts from the code's declaration, whatever a
                // previous run saved.
                AppContext.registerRealm(new AppConfig(T16.class).withAppName("Realm set on screen")
                                .withConfigId("run-" + UUID.randomUUID()),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
    }

    private static void setValidation(boolean required, AutomaticDeleteVerifiedAccount maxKeep) {
        AppConfig current = AppContext.get().getConfig(REALM);
        Realms.setRealmConfigOverride(REALM, current.getAppName(), current.isDarkTheme(),
                current.isSelfRegistrationAllowed(), !current.isLoginAllowed(), current.getSessionTimeout(),
                required, maxKeep);
    }

    private static AccountRequest register() {
        return Accounts.registerAccount(REALM, "reglage-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
    }

    @Test
    @DisplayName("Turned on from the screen, a new address's registration waits for the realm")
    void turningItOnMakesRegistrationsWait() {
        setValidation(false, AutomaticDeleteVerifiedAccount.DEFAULT);
        assertTrue(register().isCreated(), "Without validation, the account is created at once");

        setValidation(true, AutomaticDeleteVerifiedAccount.FIFTEEN_MINUTES);

        AppConfig config = AppContext.get().getConfig(REALM);
        assertTrue(config.isAccountVerificationRequired());
        assertEquals(AutomaticDeleteVerifiedAccount.FIFTEEN_MINUTES, config.getAccountRequestMaxKeep());
        AccountRequest filed = register();
        assertTrue(filed.awaitsAdmin(), "The request waits for the realm administrator");
        assertFalse(filed.awaitsUser(), "New address: no holder to wait for");
    }

    @Test
    @DisplayName("Turned off, it lets new registrations through and leaves waiting ones as they were filed")
    void turningItOffKeepsWaitingRequests() {
        setValidation(true, AutomaticDeleteVerifiedAccount.DEFAULT);
        AccountRequest waiting = register();

        setValidation(false, AutomaticDeleteVerifiedAccount.DEFAULT);

        assertFalse(AppContext.get().getConfig(REALM).isAccountVerificationRequired());
        assertTrue(Accounts.getAccountRequest(waiting.realmId(), waiting.email(), waiting.idRequest()).orElseThrow().awaitsAdmin(),
                "A request already filed keeps the rule it was filed under");
        assertTrue(register().isCreated());
    }

    @Test
    @DisplayName("Settings saved before these existed leave them to the code")
    void anOlderSaveLeavesThemUnset() {
        RealmConfigOverride older = new RealmConfigOverride(REALM, "App", false, true, false, false, 0, 0, 0, null, null, null, null, null);

        assertFalse(older.hasAccountVerification());
        assertFalse(older.hasAccountRequestMaxKeep());
        // A value no version wrote reads as unset too.
        assertFalse(new RealmConfigOverride(REALM, "App", false, true, false, false, 0, 7, 0, null, null, null, null, null).hasAccountVerification());
        assertEquals(AutomaticDeleteVerifiedAccount.DEFAULT,
                new RealmConfigOverride(REALM, "App", false, true, false, false, 0, 1, 42, null, null, null, null, null).accountRequestMaxKeep());
    }
}
