package com.projectt48.T10.functions;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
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

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The host-side kill switch for T10's auto-created administrator (Admin#setBootstrapAdminEnabled).
 * <p>
 * The switch has to cover both halves to be worth anything: refusing to create the account is
 * useless on an installation that already has one, so what matters most here is that an EXISTING
 * bootstrap admin is refused at login — its password sits in plaintext in the admin config file,
 * so a host that turned the account off must not still be reachable through it.
 * <p>
 * The account is created once and reused across runs: its address is derived from the realm id and
 * is therefore fixed, while the H2 file under target/t10-test-data survives between `mvn test`
 * runs and would reject a second registration on confUser's unique email constraint.
 */
class AdminAccountBootstrapTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static String adminEmail;
    private static String adminIdUser;

    private HttpSession session;

    @BeforeAll
    static void ensureBootstrapAdminExists() {
        adminEmail = AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM);

        if (!AppContext.get().getUserService().isEmailAlreadyLinkedToRealm(HOST_REALM, adminEmail)) {
            Accounts.registerAccount(HOST_REALM, adminEmail, "bootstrap-admin", PASSWORD)
                    .orElseThrow(() -> new AssertionError("La création du compte admin de test a échoué")).idUser();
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
                "La session ne doit pas être authentifiée après un refus");
    }

    @Test
    @DisplayName("Turning the switch off leaves ordinary accounts alone")
    void disablingDoesNotAffectOtherUsers() {
        session = new FakeHttpSession();
        String email = "ordinaire-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();

        Admin.setBootstrapAdminEnabled(false);

        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("isBootstrapAdmin only recognizes the address configured for that realm")
    void isBootstrapAdminIsRealmScoped() {
        assertTrue(AdminAccountBootstrap.isBootstrapAdmin(HOST_REALM, adminIdUser));

        // Same account, different realm: the derived address differs, so it is not that realm's
        // bootstrap admin — which is exactly why a host wanting one administrator across several
        // realms has to configure the same adminEmail on each of them.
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
        assertEquals("admin-inconnu@t10.local", AdminAccountBootstrap.bootstrapAdminEmail("INCONNU"));
    }

    @Test
    @DisplayName("An account merely holding the bootstrap address is not given DEV at startup")
    void devRoleGoesToTheBootstrapAdministratorOnly() {
        // The test account holds the bootstrap address but was self-registered — exactly what anybody
        // could do once the real bootstrap account is gone, on a realm open to sign-ups.
        AppConfig realm = AppContext.get().getConfig(HOST_REALM);
        Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER));
        try {
            AdminAccountBootstrap.ensureDevRole(realm);
            assertFalse(Roles.hasRole(HOST_REALM, adminIdUser, Role.DEV),
                    "Un compte sans ADMIN ne doit pas recevoir DEV sur la seule foi de son adresse");

            // The bootstrap account is created ADMIN: that one does get DEV.
            Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER, Role.ADMIN));
            AdminAccountBootstrap.ensureDevRole(realm);
            assertTrue(Roles.hasRole(HOST_REALM, adminIdUser, Role.DEV));
        } finally {
            Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.USER));
        }
    }
}
