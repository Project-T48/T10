package com.projectt48.T10.api;

import com.projectt48.T10.internal.AdminPageDisplay;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule that decides whether splitting the panel in two means anything: only a DEV grants DEV.
 */
@Tag("administration")
@Tag("slow")
class DevRoleTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private HttpSession adminSession;
    private String adminIdUser;
    private String targetIdUser;

    @BeforeEach
    void createAccounts() {
        adminSession = new FakeHttpSession();
        adminIdUser = register("admin");
        targetIdUser = register("cible");
        Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.ADMIN));
        Roles.setRoles(HOST_REALM, targetIdUser, Set.of(Role.USER));
    }

    private String register(String prefix) {
        String email = prefix + "-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
        // Authenticating the actor is the point: the rule reads the session's roles, not the
        // caller's word for them.
        if (prefix.equals("admin")) {
            signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, adminSession), HOST_REALM, adminSession);
        }
        return idUser;
    }

    @Test
    @DisplayName("An administrator without DEV cannot grant it")
    void plainAdminCannotGrantDev() {
        assertFalse(Permissions.canGrant(HOST_REALM, adminSession, Role.DEV.id()));

        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV), adminSession));
        assertFalse(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV),
                "A refusal must not write anything");
    }

    @Test
    @DisplayName("An administrator without DEV cannot take it away either")
    void plainAdminCannotRevokeDev() {
        // Not by refusing the save
        Roles.setRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER), adminSession);

        assertTrue(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));
    }

    @Test
    @DisplayName("An ordinary save never demotes a developer account by omission")
    void devSurvivesAnOrdinarySave() {
        // The half a checkbox-level guard alone would have missed: the form offers USER/ADMIN only,
        // so DEV is simply absent from what it sends
        Roles.setRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.ADMIN), adminSession);

        assertEquals(Set.of(Role.USER, Role.ADMIN, Role.DEV), Roles.getRoles(HOST_REALM, targetIdUser));
    }

    @Test
    @DisplayName("A DEV grants and revokes DEV")
    void devCanGrantAndRevoke() {
        Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.ADMIN, Role.DEV));
        assertTrue(Permissions.canGrant(HOST_REALM, adminSession, Role.DEV.id()));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV), adminSession);
        assertTrue(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER), adminSession);
        assertFalse(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));
    }

    @Test
    @DisplayName("A session that is not ADMIN on the realm changes no role at all")
    void nonAdminSessionChangesNoRole() {
        HttpSession userSession = new FakeHttpSession();
        String email = "user-" + UUID.randomUUID() + "@example.com";
        String userIdUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();
        Roles.setRoles(HOST_REALM, userIdUser, Set.of(Role.USER));
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, userSession), HOST_REALM, userSession);

        // Code review 0.0.155: only granting DEV was checked — a USER could make itself ADMIN.
        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, userIdUser, Set.of(Role.USER, Role.ADMIN), userSession));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.ADMIN), new FakeHttpSession()));
        assertEquals(Set.of(Role.USER), Roles.getRoles(HOST_REALM, userIdUser), "A refusal must not write anything");
        assertEquals(Set.of(Role.USER), Roles.getRoles(HOST_REALM, targetIdUser));
    }

    @Test
    @DisplayName("An unauthenticated session grants nothing")
    void anonymousSessionCannotGrantDev() {
        assertFalse(Permissions.canGrant(HOST_REALM, new FakeHttpSession(), Role.DEV.id()));
        assertFalse(Roles.hasRoleOnAnyAuthenticatedRealm((HttpSession) null, Role.DEV));
    }

    @Test
    @DisplayName("Every admin screen belongs to exactly one panel, and the two do not overlap")
    void panelsPartitionTheScreens() {
        List<AdminPageDisplay> admin = AdminPageDisplay.forRole(Role.ADMIN);
        List<AdminPageDisplay> dev = AdminPageDisplay.forRole(Role.DEV);

        assertEquals(AdminPageDisplay.values().length, admin.size() + dev.size(),
                "A screen without a panel would be unreachable, and a screen in both would cancel the separation");
        assertTrue(dev.containsAll(List.of(AdminPageDisplay.dbSystem, AdminPageDisplay.dbStructure,
                        AdminPageDisplay.realmConf, AdminPageDisplay.docT10)),
                "What touches the installation is on the developer side: " + dev);
        assertTrue(admin.contains(AdminPageDisplay.passwordPolicy),
                "The password policy stays on the administration side: it can only tighten "
                        + "what the code imposes");
        assertTrue(admin.contains(AdminPageDisplay.userManagement));
    }
}
