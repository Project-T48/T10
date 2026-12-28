package com.projectt48.T10.functions;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.realm.T21;
import com.projectt48.T10.records.RoleDefinition;
import com.projectt48.T10.security.RoleCatalog;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The installation's account and the realm's initial roles (RolesSupport#initialRoles): in the
 * expert mode no one holds the realm's own permissions, so no one could grant its roles.
 */
@Tag("administration")
class InitialRolesTest extends AppContextTestBase {

    @BeforeAll
    static void realm() {
        registerExpertRealm();
    }

    private static String register() {
        return Accounts.registerAccount(EXPERT_REALM, "initial-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), "MotDePasse2024!").orElseThrow().idUser();
    }

    @Test
    @DisplayName("An initial role no one holds goes to the installation's account; one someone holds is left alone")
    void initialRoleGoesWhereNoOneHoldsIt() {
        Set<String> initial = RoleCatalogs.initialRoles(AppContext.get().getConfig(EXPERT_REALM));
        assertEquals(Set.of(T21.OPERATION), initial);
        String installation = register();
        Roles.setRoles(EXPERT_REALM, installation, Set.of(Role.ADMIN));
        String other = register();

        AdminAccountBootstrap.giveInitialRoles(EXPERT_REALM, initial, installation);
        assertTrue(Roles.getRoleIds(EXPERT_REALM, installation).contains(T21.OPERATION));

        // Moved to another account by an operator: the next start leaves it there.
        Roles.removeRoleId(EXPERT_REALM, installation, T21.OPERATION);
        Roles.addRoleId(EXPERT_REALM, other, T21.OPERATION);
        AdminAccountBootstrap.giveInitialRoles(EXPERT_REALM, initial, installation);
        assertFalse(Roles.getRoleIds(EXPERT_REALM, installation).contains(T21.OPERATION));

        // Held by no one any more: it comes back, the realm's permissions are never held by no one.
        Roles.removeRoleId(EXPERT_REALM, other, T21.OPERATION);
        AdminAccountBootstrap.giveInitialRoles(EXPERT_REALM, initial, installation);
        assertTrue(Roles.getRoleIds(EXPERT_REALM, installation).contains(T21.OPERATION));
        Roles.removeRoleId(EXPERT_REALM, installation, T21.OPERATION);
    }

    @Test
    @DisplayName("Bootstrap account switched off: the first administrator the host provisions receives the initial roles")
    void hostProvisionedAdministratorReceivesThem() {
        com.projectt48.T10.api.Admin.setBootstrapAdminEnabled(false);
        // Its own names each time: the databases of the tests outlive a run.
        String name = "host-admin-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            String first = com.projectt48.T10.api.Admin.registerAdminAccount(EXPERT_REALM,
                    "host-admin-" + UUID.randomUUID() + "@example.com", name, "MotDePasse2024!").orElseThrow();
            assertTrue(Roles.getRoleIds(EXPERT_REALM, first).contains(T21.OPERATION));

            // Someone holds it now: a second administrator does not receive it.
            String second = com.projectt48.T10.api.Admin.registerAdminAccount(EXPERT_REALM,
                    "host-admin-" + UUID.randomUUID() + "@example.com", name + "-2", "MotDePasse2024!").orElseThrow();
            assertFalse(Roles.getRoleIds(EXPERT_REALM, second).contains(T21.OPERATION));
            Roles.removeRoleId(EXPERT_REALM, first, T21.OPERATION);
        } finally {
            com.projectt48.T10.api.Admin.setBootstrapAdminEnabled(true);
        }
    }

    @Test
    @DisplayName("An initial role the realm does not declare is refused at startup")
    void undeclaredInitialRoleIsRefused() {
        RolesSupport declared = new RolesSupport() {
            @Override
            public Map<String, RoleDefinition> roles() {
                return Map.of();
            }

            @Override
            public Set<String> initialRoles() {
                return Set.of("t21.inconnu");
            }
        };
        var problems = RoleCatalog.problems("T21", declared);
        assertEquals(1, problems.size(), String.join("\n", problems));
        assertTrue(problems.getFirst().contains("initial role [t21.inconnu]"), problems.getFirst());
    }
}
