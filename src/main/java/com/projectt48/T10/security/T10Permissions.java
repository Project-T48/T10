package com.projectt48.T10.security;

import com.projectt48.T10.enums.PermissionScope;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * T10's own permissions and the four roles it ships (docs/PLAN-PERMISSIONS.md). The {@code t10.}
 * prefix is reserved: a realm declares neither a permission nor a role under it.
 */
public final class T10Permissions {

    private T10Permissions() {
    }

    /** The reserved prefix. */
    public static final String PREFIX = "t10.";

    // ----- Realm scope

    /** Being a member of the realm: what a private view or servlet asks without @RequiredPermission. */
    public static final String ACCESS = "t10.acces";
    /** Account records and blocks. */
    public static final String ACCOUNTS_MANAGE = "t10.comptes.gerer";
    /** Granting and removing roles — within what the actor holds himself. */
    public static final String ACCOUNTS_ROLES = "t10.comptes.roles";
    /** Deciding on the registrations filed on the realm. */
    public static final String REQUESTS_VALIDATE = "t10.demandes.valider";
    /** The realm's captcha, identity providers and password rule. */
    public static final String REALM_SECURITY = "t10.realm.securite";
    /** The security monitor and the dashboard. */
    public static final String MONITORING = "t10.surveillance";
    /** The realm's audit log and configuration history. */
    public static final String LOG_READ = "t10.journal.lire";
    /** Creating an account while the realm's self-registration is closed. */
    public static final String CLOSED_REGISTRATION = "t10.inscription.fermee";

    // ----- Installation scope

    public static final String INSTALLATION_DATABASES = "t10.installation.bases";
    public static final String INSTALLATION_STRUCTURE = "t10.installation.structure";
    public static final String INSTALLATION_REALMS = "t10.installation.realms";
    /** Every realm's logs and configuration history. */
    public static final String INSTALLATION_LOGS = "t10.installation.journaux";
    public static final String INSTALLATION_DOC = "t10.installation.doc";

    // ----- Shipped roles

    public static final String ROLE_MEMBER = "t10.membre";
    public static final String ROLE_MODERATOR = "t10.moderateur";
    public static final String ROLE_ADMIN = "t10.admin";
    public static final String ROLE_OPERATOR = "t10.exploitant";

    /** Every T10 permission, by id. */
    public static final Map<String, PermissionDefinition> PERMISSIONS;
    /** The four shipped roles, by id. */
    public static final Map<String, RoleDefinition> ROLES;

    static {
        Map<String, PermissionDefinition> permissions = new LinkedHashMap<>();
        realm(permissions, ACCESS, "T10PermissionAccess");
        realm(permissions, ACCOUNTS_MANAGE, "T10PermissionAccountsManage");
        realm(permissions, ACCOUNTS_ROLES, "T10PermissionAccountsRoles");
        realm(permissions, REQUESTS_VALIDATE, "T10PermissionRequestsValidate");
        realm(permissions, REALM_SECURITY, "T10PermissionRealmSecurity");
        realm(permissions, MONITORING, "T10PermissionMonitoring");
        realm(permissions, LOG_READ, "T10PermissionLogRead");
        realm(permissions, CLOSED_REGISTRATION, "T10PermissionClosedRegistration");
        installation(permissions, INSTALLATION_DATABASES, "T10PermissionInstallationDatabases");
        installation(permissions, INSTALLATION_STRUCTURE, "T10PermissionInstallationStructure");
        installation(permissions, INSTALLATION_REALMS, "T10PermissionInstallationRealms");
        installation(permissions, INSTALLATION_LOGS, "T10PermissionInstallationLogs");
        installation(permissions, INSTALLATION_DOC, "T10PermissionInstallationDoc");
        PERMISSIONS = Collections.unmodifiableMap(permissions);

        Map<String, RoleDefinition> roles = new LinkedHashMap<>();
        roles.put(ROLE_MEMBER, RoleDefinition.of("T10RoleMember", ACCESS));
        roles.put(ROLE_MODERATOR, RoleDefinition.of("T10RoleModerator", REQUESTS_VALIDATE, LOG_READ, MONITORING)
                .includes(ROLE_MEMBER));
        roles.put(ROLE_ADMIN, RoleDefinition.of("T10RoleAdmin", ACCOUNTS_MANAGE, ACCOUNTS_ROLES, REALM_SECURITY,
                CLOSED_REGISTRATION).includes(ROLE_MODERATOR));
        roles.put(ROLE_OPERATOR, RoleDefinition.of("T10RoleOperator", INSTALLATION_DATABASES, INSTALLATION_STRUCTURE,
                INSTALLATION_REALMS, INSTALLATION_LOGS, INSTALLATION_DOC));
        ROLES = Collections.unmodifiableMap(roles);
    }

    private static void realm(Map<String, PermissionDefinition> into, String id, String label) {
        into.put(id, new PermissionDefinition(label, PermissionScope.REALM));
    }

    private static void installation(Map<String, PermissionDefinition> into, String id, String label) {
        into.put(id, new PermissionDefinition(label, PermissionScope.INSTALLATION));
    }

    /** Whether this permission counts over the whole installation. */
    public static boolean isInstallation(String permission) {
        PermissionDefinition definition = PERMISSIONS.get(permission);
        return definition != null && definition.scope() == PermissionScope.INSTALLATION;
    }

    /** The permissions of a shipped role, its includes followed — empty for an unknown id. */
    public static Set<String> permissionsOfShipped(String roleId) {
        Set<String> into = new LinkedHashSet<>();
        collect(roleId, into, new LinkedHashSet<>());
        return into;
    }

    private static void collect(String roleId, Set<String> into, Set<String> seen) {
        RoleDefinition role = ROLES.get(roleId);
        if (role == null || !seen.add(roleId)) {
            return;
        }
        into.addAll(role.permissions());
        role.includes().forEach(included -> collect(included, into, seen));
    }
}
