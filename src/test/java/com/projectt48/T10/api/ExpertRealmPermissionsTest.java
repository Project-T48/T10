package com.projectt48.T10.api;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.RequiredPermission;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T21;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A realm's own permissions and roles (the expert mode, RolesSupport) and the access rule by
 * permission (docs/PLAN-PERMISSIONS.md).
 */
@Tag("administration")
@Tag("slow")
class ExpertRealmPermissionsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @BeforeAll
    static void realm() {
        registerExpertRealm();
    }

    private record Account(String email, String idUser) {
    }

    private static Account register(String realmId) {
        String email = "expert-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        return new Account(email, idUser);
    }

    private static HttpSession logIn(String realmId, Account account) {
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(realmId, account.email(), PASSWORD, null, null, session), realmId, session);
        return session;
    }

    @Test
    @DisplayName("A realm's role gives its permissions, membership included, through its includes")
    void realmRoleGivesItsPermissions() {
        Account chief = register(EXPERT_REALM);
        Roles.setRoleIds(EXPERT_REALM, chief.idUser(), Set.of(T21.CHIEF));

        assertTrue(Permissions.has(EXPERT_REALM, chief.idUser(), T21.DELETE_MESSAGE));
        assertTrue(Permissions.has(EXPERT_REALM, chief.idUser(), T21.WARN_ACCOUNT));
        assertTrue(Roles.hasRole(EXPERT_REALM, chief.idUser(), Role.USER), "t18.moderation includes t10.membre");
        assertFalse(Roles.hasRole(EXPERT_REALM, chief.idUser(), Role.MODERATOR));
        assertEquals(Set.of(), Roles.getRoles(EXPERT_REALM, chief.idUser()), "No shipped role given as such");
    }

    @Test
    @DisplayName("No escalation: an administrator does not hold the realm's permissions, so does not grant its roles")
    void administratorCannotGrantTheRealmsRoles() {
        Account admin = register(EXPERT_REALM);
        Roles.setRoles(EXPERT_REALM, admin.idUser(), Set.of(Role.ADMIN));
        Account target = register(EXPERT_REALM);
        HttpSession session = logIn(EXPERT_REALM, admin);

        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoleIds(EXPERT_REALM, target.idUser(), Set.of(T21.MODERATION), session));
        assertTrue(Roles.getRoleIds(EXPERT_REALM, target.idUser()).stream().noneMatch(T21.MODERATION::equals));

        // Holding as much — the chief role on top — it may.
        Roles.setRoleIds(EXPERT_REALM, admin.idUser(), Set.of(Role.ADMIN.id(), T21.CHIEF));
        Admin.updateRoleIds(EXPERT_REALM, target.idUser(), Set.of(T21.MODERATION), session);
        assertTrue(Permissions.has(EXPERT_REALM, target.idUser(), T21.DELETE_MESSAGE));
    }

    @Test
    @DisplayName("A moderator grants nothing, and an administrator grants the moderator role")
    void moderatorGrantsNothing() {
        Account moderator = register(HOST_REALM);
        Roles.setRoles(HOST_REALM, moderator.idUser(), Set.of(Role.MODERATOR));
        Account admin = register(HOST_REALM);
        Roles.setRoles(HOST_REALM, admin.idUser(), Set.of(Role.ADMIN));
        Account target = register(HOST_REALM);

        HttpSession moderatorSession = logIn(HOST_REALM, moderator);
        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, target.idUser(), Set.of(Role.MODERATOR), moderatorSession));
        assertTrue(Permissions.has(HOST_REALM, moderatorSession, T10Permissions.REQUESTS_VALIDATE));
        assertFalse(Permissions.has(HOST_REALM, moderatorSession, T10Permissions.ACCOUNTS_MANAGE));

        Admin.updateRoles(HOST_REALM, target.idUser(), Set.of(Role.MODERATOR), logIn(HOST_REALM, admin));
        assertTrue(Roles.hasRole(HOST_REALM, target.idUser(), Role.MODERATOR));
        assertTrue(Roles.hasRole(HOST_REALM, target.idUser(), Role.USER));
    }

    @Test
    @DisplayName("A token carries permissions: never more than its account holds now")
    void tokenCarriesPermissions() {
        Account chief = register(EXPERT_REALM);
        Roles.setRoleIds(EXPERT_REALM, chief.idUser(), Set.of(T21.CHIEF));
        String token = Tokens.issueWithoutProof(EXPERT_REALM, chief.idUser(), "moderation", Set.of(T21.DELETE_MESSAGE), null).token();
        assertEquals(Set.of(T21.DELETE_MESSAGE), Tokens.verify(token).orElseThrow().permissions());

        Roles.setRoleIds(EXPERT_REALM, chief.idUser(), Set.of());
        assertEquals(Set.of(), Tokens.verify(token).orElseThrow().permissions(), "Taken away with the role");
        assertThrows(IllegalArgumentException.class,
                () -> Tokens.issueWithoutProof(EXPERT_REALM, chief.idUser(), "trop", Set.of(T21.WARN_ACCOUNT), null));
    }

    @Test
    @DisplayName("A role removed from the code gives nothing, and saving the account's roles drops it")
    void roleRemovedFromTheCodeIsDroppedOnSave() {
        String removed = "t21.ancien";
        Account admin = register(EXPERT_REALM);
        Roles.setRoles(EXPERT_REALM, admin.idUser(), Set.of(Role.ADMIN));
        Account target = register(EXPERT_REALM);
        Roles.setRoleIds(EXPERT_REALM, target.idUser(), Set.of(T10Permissions.ROLE_MEMBER, removed));
        assertFalse(Permissions.roles(EXPERT_REALM).containsKey(removed));
        assertTrue(Roles.getRoleIds(EXPERT_REALM, target.idUser()).contains(removed), "Still stored");

        HttpSession session = logIn(EXPERT_REALM, admin);
        assertTrue(Permissions.canGrant(EXPERT_REALM, session, removed), "It gives nothing: anyone allowed may take it");
        Admin.updateRoleIds(EXPERT_REALM, target.idUser(), Set.of(T10Permissions.ROLE_MEMBER), session);
        assertEquals(Set.of(T10Permissions.ROLE_MEMBER), Roles.getRoleIds(EXPERT_REALM, target.idUser()));
    }

    @Test
    @DisplayName("A label missing from a language is reported per key and language; the basic mode has none to report")
    void missingLabelsAreReported() {
        var expert = com.projectt48.T10.context.AppContext.get().getConfig(EXPERT_REALM);
        var missing = RoleCatalogs.missingLabels(expert);
        // T21's file names its roles only, and the chief in French only: three permissions in two languages, and it.
        assertEquals(7, missing.size(), String.join("\n", missing));
        assertTrue(missing.stream().anyMatch(line -> line.contains("T21RoleChief") && line.contains("language en")), String.join("\n", missing));
        assertTrue(missing.stream().anyMatch(line -> line.contains("T21PermissionDelete") && line.contains("language fr")), String.join("\n", missing));
        assertEquals(java.util.List.of(), RoleCatalogs.missingLabels(com.projectt48.T10.context.AppContext.get().getConfig(HOST_REALM)));
    }

    @Test
    @DisplayName("The realm's roles are named by its own file, T10's by account, and the id shows for a missing label")
    void rolesAreNamedByTheRealmsFile() {
        var expert = com.projectt48.T10.context.AppContext.get().getConfig(EXPERT_REALM);
        assertEquals("Modérateur de T21", RoleCatalogs.label(expert, T21.MODERATION, "T21RoleModeration", Locale.FRENCH));
        assertEquals("T21 moderator", RoleCatalogs.label(expert, T21.MODERATION, "T21RoleModeration", Locale.ENGLISH));
        assertEquals(T21.CHIEF, RoleCatalogs.label(expert, T21.CHIEF, "T21RoleChief", Locale.ENGLISH));

        HttpSession session = logIn(EXPERT_REALM, register(EXPERT_REALM));
        assertEquals("Modérateur de T21", Permissions.roleLabel(EXPERT_REALM, T21.MODERATION, session));
        assertEquals(T21.DELETE_MESSAGE, Permissions.permissionLabel(EXPERT_REALM, T21.DELETE_MESSAGE, session));
        String moderator = Permissions.roleLabel(EXPERT_REALM, Role.MODERATOR.id(), session);
        assertEquals(Permissions.roleLabel(HOST_REALM, Role.MODERATOR.id(), session), moderator);
        assertNotEquals("Renamed by T21", moderator, "T10's roles are never named by the realm's file");
        assertNotEquals(Role.MODERATOR.id(), moderator);
    }

    @AccountRealm(valueRealm = T21.class)
    @RequiredPermission(T21.DELETE_MESSAGE)
    static class ModerationEndpoint {
    }

    @AccountRealm(valueRealm = T11.class)
    @RequiredPermission(T10Permissions.LOG_READ)
    static class BasicRealmT10Permission {
    }

    @AccountRealm(valueRealm = T11.class)
    @RequiredPermission("t11.inconnue")
    static class BasicRealmOwnPermission {
    }

    @AccountRealm(valueRealm = T21.class)
    static class MembersOnly {
    }

    @Test
    @DisplayName("@RequiredPermission: a permission the realm knows passes, in both modes; membership by default")
    void requiredPermissionChecks() {
        assertNull(RoleCatalogs.annotationProblem(ModerationEndpoint.class));
        assertNull(RoleCatalogs.annotationProblem(BasicRealmT10Permission.class), "T10's permissions exist in the basic mode");
        String problem = RoleCatalogs.annotationProblem(BasicRealmOwnPermission.class);
        assertNotNull(problem);
        assertTrue(problem.contains("basic mode"), problem);
        assertEquals(T10Permissions.ACCESS, RoleCatalogs.requiredPermission(MembersOnly.class));
        assertEquals(T21.DELETE_MESSAGE, RoleCatalogs.requiredPermission(ModerationEndpoint.class));
    }
}
