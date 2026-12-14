package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A host realm in the expert mode (RolesSupport) — see AppContextTestBase#registerExpertRealm: two
 * permissions of its own, a moderation role that includes membership, a chief role that includes it.
 */
public class T21 implements FullRealmDefinition, RolesSupport {

    public static final String DELETE_MESSAGE = "t21.message.supprimer";
    public static final String WARN_ACCOUNT = "t21.compte.avertir";
    public static final String MODERATION = "t21.moderation";
    public static final String CHIEF = "t21.chef";

    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }

    @Override
    public Map<String, PermissionDefinition> permissions() {
        return Map.of(DELETE_MESSAGE, PermissionDefinition.realm("T21PermissionDelete"),
                WARN_ACCOUNT, PermissionDefinition.realm("T21PermissionWarn"));
    }

    @Override
    public Map<String, RoleDefinition> roles() {
        return Map.of(MODERATION, RoleDefinition.of("T21RoleModeration", DELETE_MESSAGE).includes("t10.membre"),
                CHIEF, RoleDefinition.of("T21RoleChief", WARN_ACCOUNT).includes(MODERATION));
    }
}
