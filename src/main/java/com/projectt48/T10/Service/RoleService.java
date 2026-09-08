package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.RoleDataBase;
import com.projectt48.T10.enums.Role;

import java.util.EnumSet;
import java.util.Set;

/**
 * User roles, scoped per realm (same idUser can hold different roles on different realms).
 * GUEST is never stored: it's the implicit value returned when no role is recorded for a
 * (idUser, realm) pair, complementing RouteAccess.PUBLIC at the authentication level.
 * <p>
 * Flat, non-hierarchical model: each required role is checked independently (ADMIN does not
 * imply USER unless explicitly assigned too).
 */
public class RoleService {

    private final RoleDataBase roleRepository;

    public RoleService(AccountDbManager dbManager) {
        this.roleRepository = new RoleDataBase(dbManager);
    }

    /**
     * Roles assigned to idUser on this realm. Never null; empty set (functionally GUEST) if
     * idUser is blank or nothing is recorded.
     */
    public Set<Role> getRoles(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return EnumSet.noneOf(Role.class);
        }
        return roleRepository.findRoles(realmId, idUser);
    }

    /**
     * Whether idUser has the given role on this realm. GUEST is not an assignable role but the
     * absence of one, so hasRole(..., GUEST) is always true; any other role must be explicitly
     * assigned.
     */
    public boolean hasRole(String realmId, String idUser, Role role) {
        if (role == null || role == Role.GUEST) {
            return true;
        }
        return getRoles(realmId, idUser).contains(role);
    }

    /**
     * Replaces idUser's entire role list on this realm. GUEST is silently filtered out (not
     * storable, see Role.java). Synchronized with addRole/removeRole (same instance monitor,
     * matching Service/Key.java's setKeys/verifyRescueKey pattern) — all three do a
     * read-then-write against the same row and must not interleave.
     */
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
     * Adds a role to idUser's existing list on this realm (no-op if already present or role
     * is GUEST/null). Synchronized: see setRoles.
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

    /**
     * Removes a role from idUser's existing list on this realm (no-op if absent). Synchronized:
     * see setRoles.
     */
    public synchronized void removeRole(String realmId, String idUser, Role role) {
        if (idUser == null || idUser.isBlank() || role == null) {
            return;
        }
        Set<Role> roles = getRoles(realmId, idUser);
        if (roles.remove(role)) {
            roleRepository.saveRoles(realmId, idUser, roles);
        }
    }

    /**
     * Deletes idUser's role assignment on this realm. Synchronized: see setRoles.
     */
    public synchronized void deleteRoles(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return;
        }
        roleRepository.deleteByUser(realmId, idUser);
    }
}
