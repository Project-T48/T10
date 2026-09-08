package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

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


    /**
     * Whether this session holds the role on at least one realm it is authenticated on — the exact
     * question AccountSecurityFilter asks for a view declaring {@code anyRealm = true}.
     * <p>
     * Exposed so a screen spanning every realm asks it the same way the filter does, rather than
     * inventing a second answer: a button leading to a route the filter would refuse is worse than
     * no button.
     */
    public static boolean hasRoleOnAnyAuthenticatedRealm(HttpSession session, Role role) {
        if (session == null || role == null) {
            return false;
        }
        for (String realmId : Auth.getAuthenticatedRealms(session)) {
            String idUser = ApiSupport.securityContext(realmId, session).getUserId();
            if (idUser != null && hasRole(realmId, idUser, role)) {
                return true;
            }
        }
        return false;
    }


    /** VaadinSession overload of {@link #hasRoleOnAnyAuthenticatedRealm(HttpSession, Role)}. */
    public static boolean hasRoleOnAnyAuthenticatedRealm(VaadinSession session, Role role) {
        return hasRoleOnAnyAuthenticatedRealm(VaadinSessionBridge.toHttpSession(session), role);
    }
}
