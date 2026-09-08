package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;

import java.util.Set;

// =====================================================================
public final class Roles {
    private Roles() {
        // groupe statique, non instanciable
    }


    // ===== Roles =====

    public static Set<Role> getRoles(String realmId, String idUser) {
        return AppContext.get().getRoleService().getRoles(realmId, idUser);
    }


    public static boolean hasRole(String realmId, String idUser, Role role) {
        return AppContext.get().getRoleService().hasRole(realmId, idUser, role);
    }


    public static void addRole(String realmId, String idUser, Role role) {
        Set<Role> before = AppContext.get().getRoleService().getRoles(realmId, idUser);
        AppContext.get().getRoleService().addRole(realmId, idUser, role);
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, before, after);
    }


    public static void removeRole(String realmId, String idUser, Role role) {
        Set<Role> before = AppContext.get().getRoleService().getRoles(realmId, idUser);
        AppContext.get().getRoleService().removeRole(realmId, idUser, role);
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, before, after);
    }


    /**
     * Fully replaces idUser's roles on this realm (GUEST filtered out, see RoleService.setRoles).
     */
    public static void setRoles(String realmId, String idUser, Set<Role> roles) {
        Set<Role> before = AppContext.get().getRoleService().getRoles(realmId, idUser);
        AppContext.get().getRoleService().setRoles(realmId, idUser, roles);
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, before, after);
    }
}
