package com.projectt48.T10.functions;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.BootstrapAdminInfo;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.service.BootstrapAdminService;
import com.projectt48.logFacility.LogAPI;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Automatically creates an admin account for a realm with no user yet, once the start's databases
 * are established (StructureBoot#isEstablished).
 */
public final class AdminAccountBootstrap {

    private static final String ADMIN_USERNAME = "admin";

    /** The domain a derived address ends with (admin@&lt;instance&gt;.t10.local): no mail ever reaches it. */
    public static final String PLACEHOLDER_DOMAIN = ".t10.local";

    // Programmatic switch, deliberately NOT exposed in the admin panel and NOT readable from a
    // system property: a host that provisions its own administrators turns the bootstrap account
    // off from its own startup code, and nothing reachable from a browser can turn it back on.
    private static volatile boolean bootstrapAdminEnabled = true;

    private AdminAccountBootstrap() {
        // utility class
    }

    public static boolean isEnabled() {
        return bootstrapAdminEnabled;
    }

    /**
     * Enables or disables T10's auto-created administrator account, host-side only (see
     * Admin#setBootstrapAdminEnabled, the intended entry point).
     */
    public static void setEnabled(boolean enabled) {
        bootstrapAdminEnabled = enabled;
    }

    /**
     * The address this realm's bootstrap admin uses: the host-configured one
     * (RealmSettingsSupport#adminEmail) when present, otherwise the installation's — one identity for every
     * realm whose code gives none, joining each one as a shared host-configured address does
     * (Admin#registerAdminAccount).
     */
    public static String bootstrapAdminEmail(String realmId) {
        if (AppContext.isInitialized()) {
            AppConfig config = AppContext.get().getConfig(realmId);
            if (config != null && config.getAdminEmail() != null) {
                return config.getAdminEmail();
            }
            return AppContext.get().getBootstrapAdminService().email().orElseGet(() -> derivedAdminEmail(realmId));
        }
        return derivedAdminEmail(realmId);
    }

    /**
     * The installation's derived address, admin@&lt;instance&gt;.t10.local — stable as the instance
     * is; before the instance is given, the per-realm form older installations used.
     */
    private static String derivedAdminEmail(String realmId) {
        return T10Instance.isGiven() ? "admin@" + T10Instance.id() + PLACEHOLDER_DOMAIN : legacyAdminEmail(realmId);
    }

    /** What the bootstrap admin of a realm was given before 0.0.164: admin-&lt;realm&gt;@t10.local. */
    private static String legacyAdminEmail(String realmId) {
        return "admin-" + realmId.toLowerCase(Locale.ROOT) + "@" + PLACEHOLDER_DOMAIN.substring(1);
    }

    /**
     * Keeps the installation's address the first time the administrators are seen to, and from then
     * on: the derived one — or, on an installation whose default realm already has its administrator
     * at the former per-realm address, that one, so it stays the installation's administrator.
     */
    private static void keepInstallationEmail() {
        BootstrapAdminService service = AppContext.get().getBootstrapAdminService();
        if (service.email().isPresent()) {
            return;
        }
        String defaultRealmId = AppContext.get().getDefaultRealmId();
        if (defaultRealmId == null) {
            return;
        }
        String legacy = legacyAdminEmail(defaultRealmId);
        boolean existing = Accounts.idUserForRescue(defaultRealmId, legacy)
                .filter(user -> Roles.hasRole(defaultRealmId, user.idUser(), Role.ADMIN))
                .isPresent();
        String email = existing ? legacy : derivedAdminEmail(defaultRealmId);
        service.keep(email);
        LogAPI.infoFor("T10", "AdminAccountBootstrap", "[T10] Address of the installation's administrator kept: " + email
                + (existing ? " (the administrator the default realm " + defaultRealmId + " already has)." : "."));
    }

    /** Whether this address is a derived one — at t10.local or one of its subdomains, which no mail reaches. */
    public static boolean isPlaceholder(String email) {
        if (email == null) {
            return false;
        }
        String domain = email.substring(email.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
        return domain.equals(PLACEHOLDER_DOMAIN.substring(1)) || domain.endsWith(PLACEHOLDER_DOMAIN);
    }

    /**
     * Whether idUser is this realm's auto-created administrator still holding the installation's
     * derived address — which it may replace, once, on a realm whose code gives no address.
     */
    public static boolean mayReplaceEmail(String realmId, String idUser) {
        if (!bootstrapAdminEnabled || !isBootstrapAdmin(realmId, idUser)) {
            return false;
        }
        AppConfig config = AppContext.get().getConfig(realmId);
        return config != null && config.getAdminEmail() == null
                && isPlaceholder(AppContext.get().getUserService().email(idUser));
    }

    /**
     * Gives the installation's administrator its real address: the identity's, the one kept for
     * the realms whose code gives none, and the one in each realm's configAccountAdmin file.
     */
    public static void replaceEmail(String idUser, String newEmail) {
        AppContext.get().getUserService().changeEmail(idUser, newEmail);
        AppContext.get().getBootstrapAdminService().keep(newEmail);
        for (String realmId : AppContext.get().getAllConfigs().keySet()) {
            BootstrapAdminInfo info = adminAccountInfo(realmId);
            if (info != null && Objects.equals(info.idUser(), idUser)) {
                persistAdminAccountInfo(realmId, idUser, newEmail, info.password());
            }
        }
    }

    /** Whether idUser is this realm's auto-created administrator. */
    public static boolean isBootstrapAdmin(String realmId, String idUser) {
        if (realmId == null || idUser == null || !AppContext.isInitialized()) {
            return false;
        }
        AppConfig config = AppContext.get().getConfig(realmId);
        if (config != null && config.isTechnicalRealm()) {
            return false; // never given one
        }
        String email = AppContext.get().getUserService().email(idUser);
        return email != null && email.equalsIgnoreCase(bootstrapAdminEmail(realmId));
    }

    /**
     * Iterates all realms currently registered in AppContext and creates an admin account for each
     * one that has no users yet — once the databases of this start are established, and not before:
     * an accounts database seen empty earlier may be the target of a move whose import has not run,
     * and an administrator created there would replace nobody's (the file in configAccountAdmin
     * then names an account that exists nowhere). The start calls this again when they are.
     */
    public static void ensureAdminAccounts() {
        if (!AppContext.isInitialized() || !AppLifecycleObserver.databasesEstablished()) {
            return;
        }
        keepInstallationEmail();
        for (AppConfig realmConfig : AppContext.get().getAllConfigs().values()) {
            ensureAdminAccount(realmConfig);
            ensureDevRole(realmConfig);
            ensureInitialRoles(realmConfig);
        }
    }

    /**
     * Gives the installation's account each of the realm's initial roles (RolesSupport#initialRoles)
     * no account of the realm holds — on every start, so the realm's own permissions are never held
     * by no one; a role someone holds is left alone.
     */
    static void ensureInitialRoles(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        Set<String> initial = RoleCatalogs.initialRoles(realmConfig);
        if (initial.isEmpty() || realmConfig.isTechnicalRealm() || !bootstrapAdminEnabled) {
            return;
        }
        Accounts.idUserForRescue(realmId, bootstrapAdminEmail(realmId))
                .map(UserId::idUser)
                // The address alone proves nothing.
                .filter(idUser -> Roles.hasRole(realmId, idUser, Role.ADMIN))
                .ifPresent(idUser -> giveInitialRoles(realmId, initial, idUser));
    }

    /**
     * Gives idUser — the installation's account, or an administrator the host provisions
     * (Admin#registerAdminAccount) — each of these roles no account of the realm holds.
     */
    public static void giveInitialRoles(String realmId, Set<String> initial, String idUser) {
        initial.stream()
                .filter(roleId -> !AppContext.get().getRoleService().anyHolds(realmId, roleId))
                .forEach(roleId -> {
                    Roles.addRoleId(realmId, idUser, roleId);
                    LogAPI.infoFor("T10", "AdminAccountBootstrap", "[T10] Initial role [" + roleId + "] of realm ["
                            + realmId + "] given to the administrator account " + idUser + ": no account held it.");
                });
    }

    /** Gives the bootstrap administrator the {@link Role#DEV} role, on every start. */
    static void ensureDevRole(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        if (realmConfig.isTechnicalRealm() || !bootstrapAdminEnabled) {
            return;
        }
        Accounts.idUserForRescue(realmId, bootstrapAdminEmail(realmId))
                .map(UserId::idUser)
                // The address alone proves nothing.
                .filter(idUser -> Roles.hasRole(realmId, idUser, Role.ADMIN))
                .filter(idUser -> !Roles.hasRole(realmId, idUser, Role.DEV))
                .ifPresent(idUser -> {
                    Roles.addRole(realmId, idUser, Role.DEV);
                    LogAPI.infoFor("T10", "AdminAccountBootstrap", "[T10] DEV role granted to the primary account of realm ["
                            + realmId + "] — access to the developer panel (database target, transfer, "
                            + "realm declaration).");
                });
    }

    private static void ensureAdminAccount(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();

        // A technical realm (T10's internal fallback
        if (realmConfig.isTechnicalRealm()) {
            return;
        }

        if (!bootstrapAdminEnabled) {
            // Host provisions its own administrators: never generate an account, and therefore
            // never write a plaintext password to disk for one (see persistAdminAccountInfo).
            return;
        }

        if (!Accounts.isFirstRun(realmId)) {
            return; // realm already has a user: skip bootstrap
        }

        String adminEmail = bootstrapAdminEmail(realmId);
        // 20 characters, or this realm's minimum if it asks for more
        String initialPassword = RandomText.password(realmId, 20);

        // Its file first: it is the only place its password is given, and an account nobody can enter is
        // never created again.
        try {
            writeAdminAccountInfo(realmId, new BootstrapAdminInfo("", realmId, adminEmail, initialPassword));
        } catch (IllegalStateException e) {
            LogAPI.errorFor("T10", "AdminAccountBootstrap", "[T10] Administrator account of realm " + realmId + " not created: "
                    + "its password could not be written to its file (" + e.getMessage() + "). Fix the folder and "
                    + "restart.", e);
            return;
        }

        String idUser;
        try {
            Optional<String> registered = Admin.registerAdminAccount(realmId, adminEmail, ADMIN_USERNAME, initialPassword);
            if (registered.isEmpty()) {
                LogAPI.warnFor("T10", "AdminAccountBootstrap", "[T10] Admin account bootstrap skipped for realm [" + realmId + "]: unexpected registration failure.");
                return;
            }
            idUser = registered.get();
        } catch (IllegalArgumentException e) {
            LogAPI.warnFor("T10", "AdminAccountBootstrap", "[T10] Admin account bootstrap skipped for realm [" + realmId + "]: " + e.getMessage());
            return;
        }
        Roles.addRole(realmId, idUser, Role.USER);
        // No rescue keys here: the creation ordered them, and the first login hands them over.
        persistAdminAccountInfo(realmId, idUser, adminEmail, initialPassword);
        printInitialCredentials(realmId, adminEmail, initialPassword);
    }

    /**
     * Persists the bootstrap admin account info in plaintext, over what was written before the account
     * was created. A failure is logged, not thrown: what is there already gives the password.
     */
    private static void persistAdminAccountInfo(String realmId, String idUser, String adminEmail,
                                                String initialPassword) {
        BootstrapAdminInfo info = new BootstrapAdminInfo(idUser, realmId, adminEmail, initialPassword);
        try {
            writeAdminAccountInfo(realmId, info);
        } catch (IllegalStateException e) {
            LogAPI.errorFor("T10", "AdminAccountBootstrap", "[T10] Administrator account of realm " + realmId
                    + " not saved to its file: " + e.getMessage(), e);
        }
    }

    private static void writeAdminAccountInfo(String realmId, BootstrapAdminInfo info) {
        T10Instance.files().secrets().write(CommonDir.adminAccountConf, realmId, info);
    }

    private static BootstrapAdminInfo adminAccountInfo(String realmId) {
        try {
            return T10Instance.files().secrets().read(CommonDir.adminAccountConf, realmId, BootstrapAdminInfo.class);
        } catch (IllegalStateException e) {
            LogAPI.errorFor("T10", "AdminAccountBootstrap", "[T10] Administrator account file of realm " + realmId
                    + " unreadable: " + e.getMessage(), e);
            return null;
        }
    }

    private static void printInitialCredentials(String realmId, String adminEmail, String initialPassword) {
        StringBuilder builder = new StringBuilder();

        builder.append("\n========================================================");
        builder.append("\n INITIAL ADMINISTRATOR ACCOUNT CREATED — REALM: " + realmId);
        builder.append("\n========================================================");
        builder.append("\nEmail        : " + adminEmail);
        builder.append("\n⚠️ the password is readable in clear text in the admin");
        builder.append("\n   configuration admin (" + CommonDir.adminAccountConf.getValue() + "): protect this");
        builder.append("\n file at the file system level, then change this");
        builder.append("\n password at the first sign-in.");
        builder.append("\n========================================================\n");

        System.out.println(builder);
    }

}
