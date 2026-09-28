package com.projectt48.T10.service;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.enums.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The RBAC layer every @AccountRealm(requiredRoleForNoPublicAccess = ...) check ultimately reads.
 */
@Tag("administration")
class RoleServiceTest extends DatabaseTestBase {

    private static final String REALM = "realm-roles";
    private static final String OTHER_REALM = "realm-roles-other";

    private RoleService roleService;
    private String idUser;

    @BeforeEach
    void setUp() {
        roleService = new RoleService(dbManager);
        idUser = "user-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("A user with no role recorded has none")
    void noRolesByDefault() {
        assertTrue(roleService.getRoles(REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("GUEST needs no assignment: everyone always has it")
    void guestIsAlwaysSatisfied() {
        // GUEST mirrors RouteAccess.PUBLIC
        assertTrue(roleService.hasRole(REALM, idUser, Role.GUEST));
        assertTrue(roleService.hasRole(REALM, idUser, null));
    }

    @Test
    @DisplayName("Assigned roles are persisted and read back")
    void rolesRoundTrip() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER, Role.ADMIN));

        Set<Role> roles = roleService.getRoles(REALM, idUser);
        assertEquals(EnumSet.of(Role.USER, Role.ADMIN), roles);
        assertTrue(roleService.hasRole(REALM, idUser, Role.USER));
        assertTrue(roleService.hasRole(REALM, idUser, Role.ADMIN));
    }

    @Test
    @DisplayName("ADMIN includes USER, never the reverse")
    void adminIncludesUser() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.ADMIN));

        // Found on the runtime walkthrough: an ADMIN-only token was refused a USER endpoint.
        assertTrue(roleService.hasRole(REALM, idUser, Role.USER),
                "ADMIN doit satisfaire une exigence USER");

        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER));
        assertFalse(roleService.hasRole(REALM, idUser, Role.ADMIN),
                "USER ne doit jamais satisfaire une exigence ADMIN");
    }

    @Test
    @DisplayName("DEV stands apart: it neither includes nor is included by the realm roles")
    void devStandsApart() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.DEV));
        assertFalse(roleService.hasRole(REALM, idUser, Role.ADMIN));
        assertFalse(roleService.hasRole(REALM, idUser, Role.USER));

        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER, Role.ADMIN));
        assertFalse(roleService.hasRole(REALM, idUser, Role.DEV),
                "Administrer un realm ne donne pas la main sur l'installation");
    }

    @Test
    @DisplayName("GUEST is filtered out instead of being stored")
    void guestIsNeverStored() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.GUEST, Role.USER));

        assertEquals(EnumSet.of(Role.USER), roleService.getRoles(REALM, idUser),
                "GUEST ne doit jamais être persisté");
    }

    @Test
    @DisplayName("setRoles replaces the whole set rather than merging")
    void setRolesReplaces() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER, Role.ADMIN));
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER));

        assertEquals(EnumSet.of(Role.USER), roleService.getRoles(REALM, idUser));
        assertFalse(roleService.hasRole(REALM, idUser, Role.ADMIN),
                "Retirer ADMIN via setRoles doit bien révoquer l'accès admin");
    }

    @Test
    @DisplayName("addRole and removeRole act on one role at a time")
    void addAndRemoveSingleRoles() {
        roleService.addRole(REALM, idUser, Role.USER);
        assertEquals(EnumSet.of(Role.USER), roleService.getRoles(REALM, idUser));

        roleService.addRole(REALM, idUser, Role.ADMIN);
        assertEquals(EnumSet.of(Role.USER, Role.ADMIN), roleService.getRoles(REALM, idUser));

        roleService.removeRole(REALM, idUser, Role.ADMIN);
        assertEquals(EnumSet.of(Role.USER), roleService.getRoles(REALM, idUser));
    }

    @Test
    @DisplayName("Adding the same role twice is idempotent")
    void addingTwiceIsIdempotent() {
        roleService.addRole(REALM, idUser, Role.USER);
        roleService.addRole(REALM, idUser, Role.USER);

        assertEquals(1, roleService.getRoles(REALM, idUser).size());
    }

    @Test
    @DisplayName("Adding GUEST is a no-op")
    void addingGuestIsANoOp() {
        roleService.addRole(REALM, idUser, Role.GUEST);
        assertTrue(roleService.getRoles(REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("Removing an absent role changes nothing")
    void removingAbsentRoleIsHarmless() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER));
        roleService.removeRole(REALM, idUser, Role.ADMIN);

        assertEquals(EnumSet.of(Role.USER), roleService.getRoles(REALM, idUser));
    }

    @Test
    @DisplayName("Roles are scoped per realm")
    void rolesAreScopedPerRealm() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.ADMIN));

        // Being an admin on one realm must never grant admin on another
        assertTrue(roleService.hasRole(REALM, idUser, Role.ADMIN));
        assertFalse(roleService.hasRole(OTHER_REALM, idUser, Role.ADMIN),
                "Un rôle ne doit valoir que sur son propre realm");
        assertTrue(roleService.getRoles(OTHER_REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("Roles are scoped per user")
    void rolesAreScopedPerUser() {
        String T10User = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.ADMIN));

        assertFalse(roleService.hasRole(REALM, T10User, Role.ADMIN));
    }

    @Test
    @DisplayName("deleteRoles clears the assignment")
    void deleteRolesClearsEverything() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.USER, Role.ADMIN));
        roleService.deleteRoles(REALM, idUser);

        assertTrue(roleService.getRoles(REALM, idUser).isEmpty());
        assertFalse(roleService.hasRole(REALM, idUser, Role.ADMIN));
    }

    @Test
    @DisplayName("An empty set revokes everything")
    void emptySetRevokesEverything() {
        roleService.setRoles(REALM, idUser, EnumSet.of(Role.ADMIN));
        roleService.setRoles(REALM, idUser, EnumSet.noneOf(Role.class));

        assertTrue(roleService.getRoles(REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("A blank idUser is refused on write and empty on read")
    void blankIdUserIsHandled() {
        assertThrows(IllegalArgumentException.class,
                () -> roleService.setRoles(REALM, "  ", EnumSet.of(Role.USER)));

        assertTrue(roleService.getRoles(REALM, null).isEmpty());
        assertTrue(roleService.getRoles(REALM, "  ").isEmpty());
    }
}
