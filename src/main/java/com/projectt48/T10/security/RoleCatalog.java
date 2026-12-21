package com.projectt48.T10.security;

import com.projectt48.T10.enums.PermissionScope;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The permissions and roles one realm knows (docs/PLAN-PERMISSIONS.md): T10's, plus — in the expert
 * mode — those its class declares (RolesSupport), checked once ({@link #problems}).
 */
public final class RoleCatalog {

    private final boolean expert;
    private final Map<String, PermissionDefinition> permissions;
    private final Map<String, RoleDefinition> roles;

    private RoleCatalog(boolean expert, Map<String, PermissionDefinition> permissions, Map<String, RoleDefinition> roles) {
        this.expert = expert;
        this.permissions = Collections.unmodifiableMap(permissions);
        this.roles = Collections.unmodifiableMap(roles);
    }

    /** The basic mode: T10's permissions and shipped roles only. */
    public static RoleCatalog basic() {
        return new RoleCatalog(false, new LinkedHashMap<>(T10Permissions.PERMISSIONS), new LinkedHashMap<>(T10Permissions.ROLES));
    }

    /**
     * The expert mode: T10's, plus what {@code declared} says.
     *
     * @throws IllegalStateException when the declaration is refused ({@link #problems})
     */
    public static RoleCatalog of(String realmId, RolesSupport declared) {
        List<String> problems = problems(realmId, declared);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("[T10] Roles of realm " + realmId + " refused:" + System.lineSeparator()
                    + String.join(System.lineSeparator(), problems));
        }
        Map<String, PermissionDefinition> permissions = new LinkedHashMap<>(T10Permissions.PERMISSIONS);
        permissions.putAll(declared.permissions());
        Map<String, RoleDefinition> roles = new LinkedHashMap<>(T10Permissions.ROLES);
        roles.putAll(declared.roles());
        return new RoleCatalog(true, permissions, roles);
    }

    /** What is wrong with a realm's declaration, one line each — empty when nothing is. */
    public static List<String> problems(String realmId, RolesSupport declared) {
        List<String> problems = new ArrayList<>();
        Map<String, PermissionDefinition> own = declared.permissions() == null ? Map.of() : declared.permissions();
        Map<String, RoleDefinition> roles = declared.roles() == null ? Map.of() : declared.roles();
        String where = "  - realm " + realmId + ": ";

        own.forEach((id, definition) -> {
            String idProblem = idProblem(id);
            if (idProblem != null) {
                problems.add(where + "permission [" + id + "] " + idProblem);
            }
            if (definition == null || definition.labelKey().isBlank()) {
                problems.add(where + "permission [" + id + "] without a translation key.");
            } else if (definition.scope() == PermissionScope.INSTALLATION) {
                problems.add(where + "permission [" + id + "] declared on the installation scope: only T10's own "
                        + "permissions count over the installation. Declare it with PermissionDefinition.realm(...).");
            }
        });
        roles.forEach((id, role) -> {
            String idProblem = idProblem(id);
            if (idProblem != null) {
                problems.add(where + "role [" + id + "] " + idProblem);
            }
            if (role == null) {
                problems.add(where + "role [" + id + "] without a definition.");
                return;
            }
            if (role.labelKey().isBlank()) {
                problems.add(where + "role [" + id + "] without a translation key.");
            }
            for (String permission : role.permissions()) {
                if (permission.startsWith(T10Permissions.PREFIX)) {
                    problems.add(where + "role [" + id + "] gives T10's permission [" + permission + "]: T10's rights "
                            + "are granted apart, by its own roles (Role.MODERATOR, Role.ADMIN…), never inside a role "
                            + "of the realm.");
                } else if (!own.containsKey(permission)) {
                    problems.add(where + "role [" + id + "] gives the unknown permission [" + permission
                            + "]: declare it in permissions().");
                }
            }
            for (String included : role.includes()) {
                if (included.equals(T10Permissions.ROLE_MEMBER)) {
                    continue;
                }
                if (included.startsWith(T10Permissions.PREFIX)) {
                    problems.add(where + "role [" + id + "] includes T10's role [" + included + "]: only "
                            + T10Permissions.ROLE_MEMBER + " may be included; T10's other roles are granted apart.");
                } else if (!roles.containsKey(included)) {
                    problems.add(where + "role [" + id + "] includes the unknown role [" + included + "].");
                }
            }
        });
        Set<String> initial = declared.initialRoles() == null ? Set.of() : declared.initialRoles();
        for (String id : initial) {
            if (id == null || !roles.containsKey(id)) {
                problems.add(where + "initial role [" + id + "] is not one of the realm's roles(): only a role the "
                        + "realm declares may be given to the installation's account.");
            }
        }
        for (String id : roles.keySet()) {
            List<String> loop = loopFrom(id, roles, new ArrayList<>());
            if (loop != null && loop.getFirst().equals(id)) {
                problems.add(where + "roles include one another in a loop: " + String.join(" → ", loop) + ".");
                break;
            }
        }
        return problems;
    }

    /** Why a realm's id is refused — null when it is not. */
    private static @Nullable String idProblem(@Nullable String id) {
        if (id == null || id.isBlank() || !id.matches("[a-zA-Z][a-zA-Z0-9_-]*(\\.[a-zA-Z0-9_-]+)+")) {
            return "is not an id of the form prefix.action (letters, digits, - and _, parts joined by dots).";
        }
        if (id.startsWith(T10Permissions.PREFIX)) {
            return "uses the prefix t10., reserved to T10: give it the realm's own prefix.";
        }
        return null;
    }

    /** The first loop met following includes from {@code id}, or null. */
    private static @Nullable List<String> loopFrom(String id, Map<String, RoleDefinition> roles, List<String> path) {
        int at = path.indexOf(id);
        if (at >= 0) {
            List<String> loop = new ArrayList<>(path.subList(at, path.size()));
            loop.add(id);
            return loop;
        }
        RoleDefinition role = roles.get(id);
        if (role == null) {
            return null;
        }
        path.add(id);
        for (String included : role.includes()) {
            List<String> loop = loopFrom(included, roles, path);
            if (loop != null) {
                return loop;
            }
        }
        path.removeLast();
        return null;
    }

    /** Whether the realm declares its own roles. */
    public boolean isExpert() {
        return expert;
    }

    /** Every permission this realm knows, by id, T10's first. */
    public Map<String, PermissionDefinition> permissions() {
        return permissions;
    }

    /** Every role this realm knows, by id, T10's shipped roles first. */
    public Map<String, RoleDefinition> roles() {
        return roles;
    }

    public boolean isKnownRole(String roleId) {
        return roles.containsKey(roleId);
    }

    public boolean isKnownPermission(String permission) {
        return permissions.containsKey(permission);
    }

    /**
     * The permissions these roles give, includes followed — whatever the scope; a role unknown here
     * (removed from the code) gives nothing.
     */
    public Set<String> permissionsOf(Collection<String> roleIds) {
        Set<String> into = new LinkedHashSet<>();
        Set<String> seen = new LinkedHashSet<>();
        if (roleIds != null) {
            roleIds.forEach(roleId -> collect(roleId, into, seen));
        }
        return into;
    }

    private void collect(String roleId, Set<String> into, Set<String> seen) {
        RoleDefinition role = roles.get(roleId);
        if (role == null || !seen.add(roleId)) {
            return;
        }
        into.addAll(role.permissions());
        role.includes().forEach(included -> collect(included, into, seen));
    }
}
