package com.projectt48.T10.db;

import com.projectt48.T10.security.T10Permissions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What was stored before the permissions is read as what it meant (docs/PLAN-PERMISSIONS.md). */
class RoleIdsReadingTest {

    @Test
    @DisplayName("listRole: former names read as the shipped roles, ids kept, GUEST dropped")
    void formerRoleNames() {
        assertEquals(Set.of("t10.membre", "t10.admin", "t10.exploitant", "hif.chef"),
                RoleDataBase.parseRoleIds("USER, ADMIN,GUEST,DEV,hif.chef"));
        assertTrue(RoleDataBase.parseRoleIds("").isEmpty());
    }

    @Test
    @DisplayName("A token's column: a former role name reads as that role's permissions")
    void formerTokenRoles() {
        Set<String> read = ApiTokenDataBase.parsePermissions("USER,t10.journal.lire");
        assertEquals(Set.of(T10Permissions.ACCESS, T10Permissions.LOG_READ), read);
    }
}
