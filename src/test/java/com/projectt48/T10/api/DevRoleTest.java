package com.projectt48.T10.api;

import com.projectt48.T10.enums.AdminPageDisplay;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule that decides whether splitting the panel in two means anything: <b>only a DEV grants
 * DEV</b>.
 * <p>
 * Without it an administrator promotes themselves in two clicks and walks into the screens holding
 * the database target — the separation would be a label on a menu. The other half matters just as
 * much and is easy to miss: role saving REPLACES the set, so an ordinary administrator saving a
 * developer's roles must not silently demote them.
 */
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
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        // Authenticating the actor is the point: the rule reads the session's roles, not the
        // caller's word for them.
        if (prefix.equals("admin")) {
            Auth.login(HOST_REALM, email, PASSWORD, null, null, adminSession);
        }
        return idUser;
    }

    @Test
    @DisplayName("An administrator without DEV cannot grant it")
    void plainAdminCannotGrantDev() {
        assertFalse(Admin.canGrantDevRole(HOST_REALM,adminSession));

        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV), adminSession));
        assertFalse(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV),
                "Un refus ne doit rien écrire");
    }

    @Test
    @DisplayName("An administrator without DEV cannot take it away either")
    void plainAdminCannotRevokeDev() {
        // Not by refusing the save — the form does not offer the role, so every save omits it and
        // a refusal would make the screen unusable. The role is simply preserved.
        Roles.setRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER), adminSession);

        assertTrue(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));
    }

    @Test
    @DisplayName("An ordinary save never demotes a developer account by omission")
    void devSurvivesAnOrdinarySave() {
        // The half a checkbox-level guard alone would have missed: the form offers USER/ADMIN
        // only, so DEV is simply absent from what it sends — and saving REPLACES the set.
        Roles.setRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.ADMIN), adminSession);

        assertEquals(Set.of(Role.USER, Role.ADMIN, Role.DEV), Roles.getRoles(HOST_REALM, targetIdUser));
    }

    @Test
    @DisplayName("A DEV grants and revokes DEV")
    void devCanGrantAndRevoke() {
        Roles.setRoles(HOST_REALM, adminIdUser, Set.of(Role.ADMIN, Role.DEV));
        assertTrue(Admin.canGrantDevRole(HOST_REALM,adminSession));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER, Role.DEV), adminSession);
        assertTrue(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));

        Admin.updateRoles(HOST_REALM, targetIdUser, Set.of(Role.USER), adminSession);
        assertFalse(Roles.hasRole(HOST_REALM, targetIdUser, Role.DEV));
    }

    @Test
    @DisplayName("An unauthenticated session grants nothing")
    void anonymousSessionCannotGrantDev() {
        assertFalse(Admin.canGrantDevRole(HOST_REALM,new FakeHttpSession()));
        assertFalse(Roles.hasRoleOnAnyAuthenticatedRealm((HttpSession) null, Role.DEV));
    }

    @Test
    @DisplayName("Every admin screen belongs to exactly one panel, and the two do not overlap")
    void panelsPartitionTheScreens() {
        List<AdminPageDisplay> admin = AdminPageDisplay.forRole(Role.ADMIN);
        List<AdminPageDisplay> dev = AdminPageDisplay.forRole(Role.DEV);

        assertEquals(AdminPageDisplay.values().length, admin.size() + dev.size(),
                "Un écran sans panel serait inatteignable, et un écran dans les deux annulerait la séparation");
        assertTrue(dev.containsAll(List.of(AdminPageDisplay.dbConf, AdminPageDisplay.dbTransfer,
                        AdminPageDisplay.realmConf, AdminPageDisplay.docT10)),
                "Ce qui touche à l'installation est côté développeur : " + dev);
        assertTrue(admin.contains(AdminPageDisplay.passwordPolicy),
                "La politique de mot de passe reste côté administration : elle ne peut que durcir "
                        + "ce que le code impose");
        assertTrue(admin.contains(AdminPageDisplay.userManagement));
    }
}
