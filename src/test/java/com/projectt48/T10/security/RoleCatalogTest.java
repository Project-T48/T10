package com.projectt48.T10.security;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;
import com.projectt48.T10.enums.PermissionScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The catalog of permissions and roles, without a database (docs/PLAN-PERMISSIONS.md). */
class RoleCatalogTest {

    private static RolesSupport declaring(Map<String, PermissionDefinition> permissions, Map<String, RoleDefinition> roles) {
        return new RolesSupport() {
            @Override
            public Map<String, PermissionDefinition> permissions() {
                return permissions;
            }

            @Override
            public Map<String, RoleDefinition> roles() {
                return roles;
            }
        };
    }

    private static String joined(List<String> problems) {
        return String.join("\n", problems);
    }

    @Test
    @DisplayName("The shipped roles nest: admin gives all a moderator has, a moderator all a member has; the operator is apart")
    void shippedRolesNest() {
        assertTrue(Role.ADMIN.satisfies(Role.MODERATOR));
        assertTrue(Role.ADMIN.satisfies(Role.USER));
        assertTrue(Role.MODERATOR.satisfies(Role.USER));
        assertFalse(Role.MODERATOR.satisfies(Role.ADMIN));
        assertFalse(Role.DEV.satisfies(Role.USER), "Running the installation is not being a member of a realm");
        assertFalse(Role.ADMIN.satisfies(Role.DEV));
        assertTrue(Role.anySatisfies(Set.of(Role.MODERATOR), Role.USER));
        assertEquals(Set.of(T10Permissions.ACCESS), T10Permissions.permissionsOfShipped(T10Permissions.ROLE_MEMBER));
    }

    @Test
    @DisplayName("A former role name reads as the shipped role it was")
    void formerNamesRead() {
        assertEquals(Role.ADMIN, Role.of("ADMIN").orElseThrow());
        assertEquals(Role.DEV, Role.of("t10.exploitant").orElseThrow());
        assertTrue(Role.of("GUEST").isEmpty(), "GUEST is no role");
        assertTrue(Role.of("hif.chef").isEmpty());
    }

    @Test
    @DisplayName("A correct declaration passes, and its roles give their permissions through their includes")
    void correctDeclaration() {
        RolesSupport declared = declaring(
                Map.of("hif.message.supprimer", PermissionDefinition.realm("HiFDelete")),
                Map.of("hif.moderation", RoleDefinition.of("HiFModeration", "hif.message.supprimer").includes("t10.membre"),
                        "hif.chef", RoleDefinition.of("HiFChief").includes("hif.moderation")));
        assertEquals(List.of(), RoleCatalog.problems("HiF", declared));

        RoleCatalog catalog = RoleCatalog.of("HiF", declared);
        assertTrue(catalog.isExpert());
        assertEquals(Set.of("hif.message.supprimer", T10Permissions.ACCESS), catalog.permissionsOf(Set.of("hif.chef")));
        assertEquals(Set.of(), catalog.permissionsOf(Set.of("hif.retire")), "A role removed from the code gives nothing");
    }

    @Test
    @DisplayName("Every refusal of a declaration is said, one line each")
    void refusedDeclarations() {
        String problems = joined(RoleCatalog.problems("HiF", declaring(
                Map.of("t10.mine", PermissionDefinition.realm("X"),
                        "hif.partout", new PermissionDefinition("Y", PermissionScope.INSTALLATION),
                        "sanspoint", PermissionDefinition.realm("Z")),
                Map.of("hif.a", RoleDefinition.of("A", T10Permissions.LOG_READ, "hif.inconnue"),
                        "hif.b", RoleDefinition.of("B").includes("t10.admin", "hif.absent"),
                        "hif.c", RoleDefinition.of("C").includes("hif.d"),
                        "hif.d", RoleDefinition.of("D").includes("hif.c")))));

        assertTrue(problems.contains("[t10.mine] uses the prefix t10."), problems);
        assertTrue(problems.contains("[hif.partout] declared on the installation scope"), problems);
        assertTrue(problems.contains("[sanspoint] is not an id"), problems);
        assertTrue(problems.contains("gives T10's permission [t10.journal.lire]"), problems);
        assertTrue(problems.contains("unknown permission [hif.inconnue]"), problems);
        assertTrue(problems.contains("includes T10's role [t10.admin]"), problems);
        assertTrue(problems.contains("unknown role [hif.absent]"), problems);
        assertTrue(problems.contains("in a loop"), problems);
        assertThrows(IllegalStateException.class, () -> RoleCatalog.of("HiF", declaring(Map.of(),
                Map.of("t10.x", RoleDefinition.of("X")))));
    }
}
