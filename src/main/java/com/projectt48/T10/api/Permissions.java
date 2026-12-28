package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.service.RoleService;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What an account may do (docs/PLAN-PERMISSIONS.md): the permissions its roles give, on the realm
 * it holds them on — T10's installation permissions only on the default realm.
 *
 * <pre>{@code
 * if (Permissions.has(realmId, session, "hif.message.supprimer")) { ... }
 * }</pre>
 */
public final class Permissions {

    private Permissions() {
    }

    /** Whether the account this session holds on this realm, authenticated there, has the permission. */
    public static boolean has(String realmId, HttpSession session, String permission) {
        if (realmId == null || session == null || permission == null || !Auth.isAuthenticated(realmId, session)) {
            return false;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return idUser != null && has(realmId, idUser, permission);
    }

    /** Whether idUser has the permission on this realm. */
    public static boolean has(String realmId, String idUser, String permission) {
        return AppContext.get().getRoleService().hasPermission(realmId, idUser, permission);
    }

    /** Every permission idUser has on this realm. */
    public static Set<String> of(String realmId, String idUser) {
        return AppContext.get().getRoleService().getPermissions(realmId, idUser);
    }

    /** The realms this session is authenticated on where it has the permission, in registration order. */
    public static List<String> realmsWith(HttpSession session, String permission) {
        List<String> realms = new ArrayList<>();
        if (session == null || permission == null) {
            return realms;
        }
        for (String realmId : Auth.getAuthenticatedRealms(session)) {
            if (has(realmId, session, permission)) {
                realms.add(realmId);
            }
        }
        return realms;
    }

    /** Whether this session has the permission on at least one realm it is authenticated on. */
    public static boolean hasOnAnyRealm(HttpSession session, String permission) {
        return !realmsWith(session, permission).isEmpty();
    }

    /** What this realm knows, by id: T10's permissions, plus its own in the expert mode. */
    public static Map<String, PermissionDefinition> permissions(String realmId) {
        return RoleCatalogs.forRealm(realmId).permissions();
    }

    /** The same for the roles. */
    public static Map<String, RoleDefinition> roles(String realmId) {
        return RoleCatalogs.forRealm(realmId).roles();
    }

    /**
     * Whether this session may grant or take this role on this realm: it holds t10.comptes.roles
     * there, and every permission the role gives (no escalation — the realm's own permissions
     * included, so a realm's role is given by whoever holds as much).
     */
    public static boolean canGrant(String realmId, HttpSession session, String roleId) {
        if (!has(realmId, session, com.projectt48.T10.security.T10Permissions.ACCOUNTS_ROLES)) {
            return false;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return of(realmId, idUser).containsAll(RoleService.permissionsOfRole(realmId, roleId));
    }

    /**
     * A role's name for this session: its label from the realm's own file (RolesSupport#labelBundle),
     * {@code account} otherwise; its id when the realm does not know it or no file names it.
     */
    public static String roleLabel(String realmId, String roleId, HttpSession session) {
        RoleDefinition role = roles(realmId).get(roleId);
        return role == null ? roleId : label(realmId, roleId, role.labelKey(), session);
    }

    /** A permission's name for this session, the same way as {@link #roleLabel}. */
    public static String permissionLabel(String realmId, String permission, HttpSession session) {
        PermissionDefinition definition = permissions(realmId).get(permission);
        return definition == null ? permission : label(realmId, permission, definition.labelKey(), session);
    }

    private static String label(String realmId, String id, String labelKey, HttpSession session) {
        return RoleCatalogs.label(AppContext.get().getConfig(realmId), id, labelKey, I18n.getLocale(session));
    }
}
