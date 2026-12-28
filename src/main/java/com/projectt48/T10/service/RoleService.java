package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RoleDataBase;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.security.T10Permissions;

import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The roles of each account, per realm (the same idUser holds different roles on different realms),
 * and the permissions they give (docs/PLAN-PERMISSIONS.md). Stored as role ids; the Role enum names
 * the shipped ones.
 */
public class RoleService {

    private final RoleDataBase roleRepository;

    public RoleService(DbManager dbManager) {
        this.roleRepository = new RoleDataBase(dbManager);
    }

    /** The ids of the roles idUser holds on this realm — T10's and the realm's, known or not. */
    public Set<String> getRoleIds(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return new LinkedHashSet<>();
        }
        return roleRepository.findRoleIds(realmId, idUser);
    }

    /** The same for several accounts, read together — those without a role left out. */
    public Map<String, Set<String>> getRoleIds(String realmId, Collection<String> idUsers) {
        return roleRepository.findRoleIds(realmId, idUsers);
    }

    /** The shipped roles idUser holds on this realm, as given — the realm's own roles left out. */
    public Set<Role> getRoles(String realmId, String idUser) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (String roleId : getRoleIds(realmId, idUser)) {
            Role.of(roleId).ifPresent(roles::add);
        }
        return roles;
    }

    /**
     * The permissions idUser holds on this realm, through every role it holds there — the
     * installation's counted only on the default realm.
     */
    public Set<String> getPermissions(String realmId, String idUser) {
        return permissionsOf(realmId, getRoleIds(realmId, idUser));
    }

    /** The permissions these roles give on this realm — the installation's only on the default realm. */
    public static Set<String> permissionsOf(String realmId, Collection<String> roleIds) {
        Set<String> permissions = RoleCatalogs.forRealm(realmId).permissionsOf(roleIds);
        if (!isDefaultRealm(realmId)) {
            permissions.removeIf(T10Permissions::isInstallation);
        }
        return permissions;
    }

    /** The permissions a role gives wherever it counts, installation's included. */
    public static Set<String> permissionsOfRole(String realmId, String roleId) {
        return RoleCatalogs.forRealm(realmId).permissionsOf(Set.of(roleId));
    }

    public boolean hasPermission(String realmId, String idUser, String permission) {
        return permission != null && getPermissions(realmId, idUser).contains(permission);
    }

    /**
     * Whether idUser holds, on this realm, every permission of this shipped role — by that role or
     * any that gives as much. GUEST is always held.
     */
    public boolean hasRole(String realmId, String idUser, Role role) {
        if (role == null || role == Role.GUEST) {
            return true;
        }
        return getPermissions(realmId, idUser).containsAll(T10Permissions.permissionsOfShipped(role.id()));
    }

    /** Replaces every role idUser holds on this realm. */
    public synchronized void setRoleIds(String realmId, String idUser, Collection<String> roleIds) {
        if (idUser == null || idUser.isBlank()) {
            throw new IllegalArgumentException("idUser cannot be empty.");
        }
        Set<String> sanitized = new LinkedHashSet<>();
        if (roleIds != null) {
            roleIds.stream().filter(id -> id != null && !id.isBlank()).map(String::trim).forEach(sanitized::add);
        }
        roleRepository.saveRoleIds(realmId, idUser, sanitized);
    }

    /**
     * Replaces the shipped roles idUser holds on this realm — the realm's own roles it holds are
     * kept.
     */
    public synchronized void setRoles(String realmId, String idUser, Set<Role> roles) {
        Set<String> ids = new LinkedHashSet<>();
        getRoleIds(realmId, idUser).stream().filter(id -> Role.of(id).isEmpty()).forEach(ids::add);
        if (roles != null) {
            roles.stream().filter(r -> r != null && r != Role.GUEST).map(Role::id).forEach(ids::add);
        }
        setRoleIds(realmId, idUser, ids);
    }

    /** Adds a role (no-op if already held or GUEST/null). */
    public synchronized void addRole(String realmId, String idUser, Role role) {
        if (role != null && role != Role.GUEST) {
            addRoleId(realmId, idUser, role.id());
        }
    }

    public synchronized void addRoleId(String realmId, String idUser, String roleId) {
        if (idUser == null || idUser.isBlank() || roleId == null || roleId.isBlank()) {
            return;
        }
        Set<String> ids = getRoleIds(realmId, idUser);
        if (ids.add(roleId)) {
            roleRepository.saveRoleIds(realmId, idUser, ids);
        }
    }

    /** Removes a role (no-op if absent). */
    public synchronized void removeRole(String realmId, String idUser, Role role) {
        if (role != null && role != Role.GUEST) {
            removeRoleId(realmId, idUser, role.id());
        }
    }

    public synchronized void removeRoleId(String realmId, String idUser, String roleId) {
        if (idUser == null || idUser.isBlank() || roleId == null) {
            return;
        }
        Set<String> ids = getRoleIds(realmId, idUser);
        if (ids.remove(roleId)) {
            roleRepository.saveRoleIds(realmId, idUser, ids);
        }
    }

    /** Whether any account holds this role id on this realm. */
    public boolean anyHolds(String realmId, String roleId) {
        return roleId != null && roleRepository.anyHolds(realmId, roleId);
    }

    /** Deletes idUser's role assignment on this realm. */
    public synchronized void deleteRoles(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return;
        }
        roleRepository.deleteByUser(realmId, idUser);
    }

    private static boolean isDefaultRealm(String realmId) {
        return AppContext.isInitialized() && AppContext.get().ownsGlobalSettings(realmId);
    }
}
