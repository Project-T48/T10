package com.projectt48.T10.functions;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.realm.T18;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The host-side kill switch for T10's auto-created administrator (Admin#setBootstrapAdminEnabled).
 */
@Tag("administration")
class AdminAccountBootstrapTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static String adminEmail;
    private static String adminIdUser;

    private HttpSession session;

    @BeforeAll
    static void ensureBootstrapAdminExists() {
        adminEmail = AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM);

        if (AppContext.get().getUserService().idUserByEmail(adminEmail)
                .filter(id -> AppContext.get().getUserService().realmIds(id).contains(HOST_REALM)).isEmpty()) {
            Accounts.registerAccount(HOST_REALM, adminEmail, "bootstrap-admin", PASSWORD)
                    .orElseThrow(() -> new AssertionError("Creating the test admin account failed")).idUser();
        }
        adminIdUser = AppContext.get().getUserService().idUserForRescue(HOST_REALM, adminEmail).idUser();
    }

    @AfterEach
    void reEnable() {
        // Process-wide switch with no reset of its own: leaving it off would silently disable the
        // account for every test class that runs after this one.
        Admin.setBootstrapAdminEnabled(true);
    }

    @Test
    @DisplayName("No administrator before the databases are established: an empty accounts database may be a move's target, not yet imported")
    void noAdministratorBeforeTheDatabasesAreEstablished() {
        // This JVM's start never settled its databases (AppLifecycleObserver#databasesKnown is not
        // called here): the state of a start that applies a move, before the import fills it.
        assertFalse(AppLifecycleObserver.databasesEstablished());
        String realmId = "T18";
        if (!AppContext.get().isRealmRegistered(realmId)) {
            AppContext.registerRealm(new AppConfig(T18.class).withAppName("Realm without users"),
                    AppContext.get().getDatabases(), AppContext.get().getKeyService());
        }
        assertTrue(Accounts.isFirstRun(realmId));

        AdminAccountBootstrap.ensureAdminAccounts();

        assertTrue(Accounts.isFirstRun(realmId), "Nobody created in a database not yet established");
        assertTrue(Accounts.idUserForRescue(realmId, AdminAccountBootstrap.bootstrapAdminEmail(realmId)).isEmpty());
    }

    @Test
    @DisplayName("The bootstrap admin is enabled by default")
    void enabledByDefault() {
        assertTrue(Admin.isBootstrapAdminEnabled());
    }

    @Test
    @DisplayName("With the switch on, the bootstrap admin logs in normally")
    void enabledAdminCanLogIn() {
        session = new FakeHttpSession();

        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, adminEmail, PASSWORD, null, null, session));

        assertEquals(adminIdUser, success.idUser());
    }

    @Test
    @DisplayName("With the switch off, the bootstrap admin is refused despite correct credentials")
    void disabledAdminIsRefused() {
        session = new FakeHttpSession();
        Admin.setBootstrapAdminEnabled(false);

        AuthResult.Blocked blocked = assertInstanceOf(AuthResult.Blocked.class,
                Auth.login(HOST_REALM, adminEmail, PASSWORD, null, null, session));

        // -1 is the permanent-block marker: only the host's own code can lift this one.
        assertEquals(-1, blocked.unblockAtEpochMs());
        assertFalse(Auth.isAuthenticated(HOST_REALM, session),
                "The session must not be authenticated after a refusal");
    }

    @Test
    @DisplayName("Turning the switch off leaves ordinary accounts alone")
    void disablingDoesNotAffectOtherUsers() {
        session = new FakeHttpSession();
        String email = "ordinaire-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();

        Admin.setBootstrapAdminEnabled(false);

        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("isBootstrapAdmin only recognizes the address configured for that realm")
    void isBootstrapAdminIsRealmScoped() {
        assertTrue(AdminAccountBootstrap.isBootstrapAdmin(HOST_REALM, adminIdUser));

        // Same account, different realm: the derived address differs, so it is not that realm's
        // bootstrap admin
        assertFalse(AdminAccountBootstrap.isBootstrapAdmin(TECHNICAL_REALM, adminIdUser));
    }

    @Test
    @DisplayName("isBootstrapAdmin tolerates missing arguments")
    void isBootstrapAdminHandlesNulls() {
        assertFalse(AdminAccountBootstrap.isBootstrapAdmin(null, adminIdUser));
        assertFalse(AdminAccountBootstrap.isBootstrapAdmin(HOST_REALM, null));
    }

    @Test
    @DisplayName("An unconfigured realm falls back to the derived per-realm address")
    void unconfiguredRealmUsesDerivedAddress() {
        // No AppConfig#withAdminEmail on the test realms, so the derived form applies.
        assertEquals("admin-t11@t10.local", AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM));
        assertEquals("admin-unknown@t10.local", AdminAccountBootstrap.bootstrapAdminEmail("UNKNOWN"));
    }

    @Test
    @DisplayName("An account merely holding the bootstrap address is not given DEV at startup")
    void devRoleGoesToTheBootstrapAdministratorOnly() {
        // The test account holds the bootstrap address but was self-registered
        AppConfig realm = AppContext.get().getConfig(HOST_REALM);
        Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER));
        try {
            AdminAccountBootstrap.ensureDevRole(realm);
            assertFalse(Roles.hasRole(HOST_REALM, adminIdUser, Role.DEV),
                    "An account without ADMIN must not receive DEV on the strength of its address alone");

            // The bootstrap account is created ADMIN: that one does get DEV.
            Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER, Role.ADMIN));
            AdminAccountBootstrap.ensureDevRole(realm);
            assertTrue(Roles.hasRole(HOST_REALM, adminIdUser, Role.DEV));
        } finally {
            Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER));
        }
    }
}
