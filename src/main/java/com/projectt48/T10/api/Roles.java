package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.service.RoleService;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The roles of each account, per realm (docs/PLAN-PERMISSIONS.md). The Role enum names T10's shipped
 * roles (the basic mode); a realm in the expert mode (RolesSupport) has its own, by id. No check of
 * the caller here: this is the host's code speaking — an administrator's change goes through
 * Admin#updateRoles, which refuses an escalation.
 */
public final class Roles {
    private Roles() {
    }

    private static RoleService service() {
        return AppContext.get().getRoleService();
    }

    // ===== Shipped roles (Role)

    /** The shipped roles idUser holds on this realm, as given — the realm's own left out. */
    public static Set<Role> getRoles(String realmId, String idUser) {
        return service().getRoles(realmId, idUser);
    }

    /** Whether idUser holds every permission of this shipped role on this realm (GUEST always). */
    public static boolean hasRole(String realmId, String idUser, Role role) {
        return service().hasRole(realmId, idUser, role);
    }

    public static void addRole(String realmId, String idUser, Role role) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().addRole(realmId, idUser, role);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    public static void removeRole(String realmId, String idUser, Role role) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().removeRole(realmId, idUser, role);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    /**
     * Replaces idUser's shipped roles on this realm (GUEST filtered out) — the realm's own roles it
     * holds are kept.
     */
    public static void setRoles(String realmId, String idUser, Set<Role> roles) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().setRoles(realmId, idUser, roles);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    // ===== Every role, by id

    /** The ids of every role idUser holds on this realm, T10's and the realm's. */
    public static Set<String> getRoleIds(String realmId, String idUser) {
        return service().getRoleIds(realmId, idUser);
    }

    /** The same for several accounts, read together — those without a role left out. */
    public static Map<String, Set<String>> getRoleIds(String realmId, Collection<String> idUsers) {
        return service().getRoleIds(realmId, idUsers);
    }

    /** Replaces every role idUser holds on this realm. */
    public static void setRoleIds(String realmId, String idUser, Collection<String> roleIds) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().setRoleIds(realmId, idUser, roleIds);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    public static void addRoleId(String realmId, String idUser, String roleId) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().addRoleId(realmId, idUser, roleId);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    public static void removeRoleId(String realmId, String idUser, String roleId) {
        Set<String> before = getRoleIds(realmId, idUser);
        service().removeRoleId(realmId, idUser, roleId);
        ApiSupport.fireRoleChanged(realmId, idUser, before, getRoleIds(realmId, idUser));
    }

    // ===== Sessions

    /**
     * Whether this session holds the role on at least one realm it is authenticated on — the exact
     * question AccountSecurityFilter asks for a view declaring {@code anyRealm = true}.
     */
    public static boolean hasRoleOnAnyAuthenticatedRealm(HttpSession session, Role role) {
        return !authenticatedRealmsWithRole(session, role).isEmpty();
    }

    /**
     * The realms this session is authenticated on where the account it holds THERE carries the
     * role, in registration order.
     */
    public static List<String> authenticatedRealmsWithRole(HttpSession session, Role role) {
        List<String> realms = new ArrayList<>();
        if (session == null || role == null) {
            return realms;
        }
        for (String realmId : Auth.getAuthenticatedRealms(session)) {
            String idUser = ApiSupport.securityContext(realmId, session).getUserId();
            if (idUser != null && hasRole(realmId, idUser, role)) {
                realms.add(realmId);
            }
        }
        return realms;
    }
}
