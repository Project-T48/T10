package com.projectt48.T10.testing;

import com.projectt48.T10.Service.Key;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T14;
import com.projectt48.T10.records.AppConfig;
import org.junit.jupiter.api.BeforeAll;

/**
 * Boots a real AppContext once per JVM for the tests that need one (anything reaching
 * the api classes, Service/User or Rgpd, which all resolve their realm through the singleton).
 * <p>
 * Registration is shared rather than repeated per test class on purpose: AppContext is a
 * process-wide singleton with no reset, and resolveDefaultRealm() throws as soon as two distinct
 * realms both claim to be the default. Two test classes each registering their own default realm
 * would break each other depending on execution order — so every class goes through this one
 * definition instead.
 * <p>
 * HOST_REALM (T11) is the application realm: login and self-registration open, and the declared
 * default. TECHNICAL_REALM (T10) stands in for T10's own internal fallback realm — login disabled,
 * flagged technical. SECOND_HOST_REALM (T14) is a second application realm, registered only by the
 * classes that ask for it (registerSecondHostRealm).
 */
public abstract class AppContextTestBase extends DatabaseTestBase {

    public static final String HOST_REALM = "T11";
    public static final String TECHNICAL_REALM = "T10";
    public static final String SECOND_HOST_REALM = "T14";

    private static volatile boolean realmsRegistered;

    @BeforeAll
    static void registerSharedRealms() {
        // @BeforeAll runs once per test class; the flag makes it once per JVM.
        synchronized (AppContextTestBase.class) {
            if (realmsRegistered) {
                return;
            }
            Key keyService = new Key(dbManager);

            AppContext.registerRealm(new AppConfig(T10.class)
                    .withSelfRegistrationDisabled()
                    .withLoginDisabled()
                    .withTechnicalRealm(), dbManager, keyService);

            AppContext.registerRealm(new AppConfig(T11.class).withAppName("Application Hôte")
                    .withDefaultRealm(), dbManager, keyService);

            realmsRegistered = true;
        }
    }

    /**
     * Registers T14, a second host realm with login and self-registration open — for tests where one
     * session is logged into two realms, or one identity is linked to both. Not the default realm.
     * Called from a class's own @BeforeAll, which runs after this base's; the singleton keeps the realm
     * for the rest of the run either way.
     */
    protected static void registerSecondHostRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(SECOND_HOST_REALM)) {
                AppContext.registerRealm(new AppConfig(T14.class).withAppName("Second realm hôte"),
                        AppContext.get().getDbManager(), AppContext.get().getKeyService());
            }
        }
    }
}
