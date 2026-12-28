package com.projectt48.T10.testing;

import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T14;
import com.projectt48.T10.realm.T15;
import com.projectt48.T10.realm.T17;
import com.projectt48.T10.realm.T21;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Arrival;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.service.PendingOrderService;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Boots a real AppContext once per JVM for the tests that need one (anything reaching the api
 * classes, Service/User or Rgpd, which all resolve their realm through the singleton).
 */
public abstract class AppContextTestBase extends DatabaseTestBase {

    public static final String HOST_REALM = "T11";
    public static final String TECHNICAL_REALM = "T10";
    public static final String SECOND_HOST_REALM = "T14";
    public static final String VERIFYING_REALM = "T15";
    public static final String STEPS_REALM = "T17";
    public static final String EXPERT_REALM = "T21";

    private static volatile boolean realmsRegistered;

    @BeforeAll
    static void registerSharedRealms() {
        // @BeforeAll runs once per test class
        synchronized (AppContextTestBase.class) {
            if (realmsRegistered) {
                return;
            }
            KeyService keyService = new KeyService(dbManager, vault);

            AppContext.registerRealm(new AppConfig(T10.class)
                    .withSelfRegistrationDisabled()
                    .withLoginDisabled()
                    .withTechnicalRealm(), databases, keyService);

            AppContext.registerRealm(new AppConfig(T11.class).withAppName("Host Application")
                    .withDefaultRealm(T10TestInstance.ID), databases, keyService);

            // As a host's register() does once its databases are known.
            AppContext.get().applyStoredSettings();
            realmsRegistered = true;
        }
    }

    /**
     * Registers T14, a second host realm with login and self-registration open — for tests where
     * one session is logged into two realms, or one identity is linked to both.
     */
    protected static void registerSecondHostRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(SECOND_HOST_REALM)) {
                AppContext.registerRealm(new AppConfig(T14.class).withAppName("Second host realm"),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
    }

    /**
     * Registers T15, a host realm that validates every registration
     * ({@link AppConfig#withAccountVerification}) — for the tests about requests that wait.
     */
    protected static void registerVerifyingHostRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(VERIFYING_REALM)) {
                AppContext.registerRealm(new AppConfig(T15.class).withAppName("Realm with validation")
                                .withAccountVerification(AutomaticDeleteVerifiedAccount.ONE_DAY),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
    }

    /**
     * Registers T17, a host realm declaring two registration steps — a required one and an optional
     * one — for the tests about what an account owes.
     */
    protected static void registerStepsHostRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(STEPS_REALM)) {
                AppContext.registerRealm(new AppConfig(T17.class).withAppName("Realm with steps"),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
    }

    /**
     * Registers T21, a host realm in the expert mode of the rights (RolesSupport) — for the tests
     * about a realm's own permissions and roles.
     */
    protected static void registerExpertRealm() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(EXPERT_REALM)) {
                AppContext.registerRealm(new AppConfig(T21.class).withAppName("Realm with its own roles"),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
    }

    /**
     * Gives an identity an account on one more realm the way a person does it since account
     * requests exist: registering there files a request — the address is already known — and the
     * owner approves it from a realm they are logged into.
     *
     * @param session a session logged into {@code fromRealmId} as that identity
     * @return the identity the new account belongs to
     */
    protected static String joinRealmAsOwner(String targetRealmId, String email, String username, String password,
                                             String fromRealmId, HttpSession session) {
        AccountRequest request = Accounts.registerAccount(targetRealmId, email, username, password)
                .orElseThrow(() -> new AssertionError("The account request could not be filed"));
        return Accounts.approveAccountRequest(fromRealmId, request.idRequest(), rescueKeyOf(fromRealmId, session), session)
                .orElseThrow(() -> new AssertionError("The account request could not be validated"));
    }

    /**
     * A usable rescue key of the account this session holds on this realm — what an order on the
     * requests screen spends.
     */
    protected static String rescueKeyOf(String realmId, HttpSession session) {
        String idUser = Accounts.getCurrentUser(realmId, session)
                .orElseThrow(() -> new AssertionError("The session is not logged in to " + realmId))
                .idUser();
        return RescueKeys.regenerateRescueKeysWithoutProof(realmId, idUser, false).getFirst();
    }

    /**
     * A login gone through to the end, as its holder does in a browser: past its arrival when it owes
     * one (since 0.0.170 a login owing something is held there — a new account owes its first rescue
     * keys). Only the arrival's state is settled: what it marked (orders ready, a password to replace)
     * stays, as the tests written before 0.0.170 expect.
     */
    protected static AuthResult.Success signedIn(AuthResult result, String realmId, HttpSession session) {
        if (result instanceof AuthResult.ArrivalRequired owed) {
            Arrival.done(realmId, session);
            return new AuthResult.Success(owed.idUser(), owed.deviceToken());
        }
        return assertInstanceOf(AuthResult.Success.class, result);
    }

    /**
     * An account that owes nothing any more: its first rescue keys handed over and noted, as its first
     * login in a browser does — what a single request (HTTP Basic) needs, having no arrival of its
     * own to go through.
     */
    protected static void firstKeysNoted(String realmId, String idUser) {
        PendingOrderService orders = AppContext.get().getPendingOrderService();
        orders.commitKeys(realmId, idUser, PendingOrderType.addKey,
                orders.prepareKeys(realmId, idUser, PendingOrderType.addKey));
    }

    /**
     * Credentials accepted, the session not used afterwards: usable at once ({@code Success}) or held
     * at its arrival ({@code ArrivalRequired}), the same account either way.
     */
    protected static AuthResult.Success accepted(AuthResult result) {
        if (result instanceof AuthResult.ArrivalRequired owed) {
            return new AuthResult.Success(owed.idUser(), owed.deviceToken());
        }
        return assertInstanceOf(AuthResult.Success.class, result);
    }
}
