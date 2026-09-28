package com.projectt48.T10.service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.RoleDataBase;
import com.projectt48.T10.enums.Role;

import java.util.EnumSet;
import java.util.Set;

/** User roles, scoped per realm (same idUser can hold different roles on different realms). */
public class RoleService {

    private final RoleDataBase roleRepository;

    public RoleService(AccountDbManager dbManager) {
        this.roleRepository = new RoleDataBase(dbManager);
    }

    /** Roles assigned to idUser on this realm. */
    public Set<Role> getRoles(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return EnumSet.noneOf(Role.class);
        }
        return roleRepository.findRoles(realmId, idUser);
    }

    /** Whether idUser holds the given role on this realm, or one that includes it (Role#satisfies). */
    public boolean hasRole(String realmId, String idUser, Role role) {
        if (role == null || role == Role.GUEST) {
            return true;
        }
        return Role.anySatisfies(getRoles(realmId, idUser), role);
    }

    /** Replaces idUser's entire role list on this realm. */
    public synchronized void setRoles(String realmId, String idUser, Set<Role> roles) {
        if (idUser == null || idUser.isBlank()) {
            throw new IllegalArgumentException("idUser ne peut pas être vide.");
        }
        Set<Role> sanitized = EnumSet.noneOf(Role.class);
        if (roles != null) {
            roles.stream().filter(r -> r != Role.GUEST).forEach(sanitized::add);
        }
        roleRepository.saveRoles(realmId, idUser, sanitized);
    }

    /**
     * Adds a role to idUser's existing list on this realm (no-op if already present or role is
     * GUEST/null).
     */
    public synchronized void addRole(String realmId, String idUser, Role role) {
        if (idUser == null || idUser.isBlank() || role == null || role == Role.GUEST) {
            return;
        }
        Set<Role> roles = EnumSet.copyOf(getRoles(realmId, idUser));
        if (roles.add(role)) {
            roleRepository.saveRoles(realmId, idUser, roles);
        }
    }

    /** Removes a role from idUser's existing list on this realm (no-op if absent). */
    public synchronized void removeRole(String realmId, String idUser, Role role) {
        if (idUser == null || idUser.isBlank() || role == null) {
            return;
        }
        Set<Role> roles = getRoles(realmId, idUser);
        if (roles.remove(role)) {
            roleRepository.saveRoles(realmId, idUser, roles);
        }
    }

    /** Deletes idUser's role assignment on this realm. */
    public synchronized void deleteRoles(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return;
        }
        roleRepository.deleteByUser(realmId, idUser);
    }
}
