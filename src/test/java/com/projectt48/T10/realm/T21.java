package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A host realm in the expert mode (RolesSupport) — see AppContextTestBase#registerExpertRealm: two
 * permissions of its own, a moderation role that includes membership, a chief role that includes it,
 * and an operation role given to the installation's account (initialRoles).
 */
public class T21 implements FullRealmDefinition, RolesSupport {

    public static final String DELETE_MESSAGE = "t21.message.supprimer";
    public static final String WARN_ACCOUNT = "t21.compte.avertir";
    public static final String MODERATION = "t21.moderation";
    public static final String CHIEF = "t21.chef";
    public static final String MANAGE_CONFIGURATION = "t21.configuration.gerer";
    /** Given to the installation's account (initialRoles) — and by no test to anyone else. */
    public static final String OPERATION = "t21.exploitation";

    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }

    @Override
    public Map<String, PermissionDefinition> permissions() {
        return Map.of(DELETE_MESSAGE, PermissionDefinition.realm("T21PermissionDelete"),
                WARN_ACCOUNT, PermissionDefinition.realm("T21PermissionWarn"),
                MANAGE_CONFIGURATION, PermissionDefinition.realm("T21PermissionConfiguration"));
    }

    @Override
    public Map<String, RoleDefinition> roles() {
        return Map.of(MODERATION, RoleDefinition.of("T21RoleModeration", DELETE_MESSAGE).includes("t10.membre"),
                CHIEF, RoleDefinition.of("T21RoleChief", WARN_ACCOUNT).includes(MODERATION),
                OPERATION, RoleDefinition.of("T21RoleOperation", MANAGE_CONFIGURATION));
    }

    @Override
    public Set<String> initialRoles() {
        return Set.of(OPERATION);
    }

    /** t21_fr and t21_en: the roles only, and T21RoleChief in French only. */
    @Override
    public String labelBundle() {
        return "t21";
    }
}
