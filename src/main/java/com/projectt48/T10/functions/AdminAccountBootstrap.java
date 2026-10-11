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
import com.projectt48.logFacility.LogAPI;

import java.util.Locale;
import java.util.Optional;

/**
 * Automatically creates an admin account for a realm with no user yet, once the start's databases
 * are established (StructureBoot#isEstablished).
 */
public final class AdminAccountBootstrap {

    private static final String ADMIN_USERNAME = "admin";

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
     * (AppConfig#withAdminEmail) when present, otherwise a per-realm derived default.
     */
    public static String bootstrapAdminEmail(String realmId) {
        if (AppContext.isInitialized()) {
            AppConfig config = AppContext.get().getConfig(realmId);
            if (config != null && config.getAdminEmail() != null) {
                return config.getAdminEmail();
            }
        }
        return derivedAdminEmail(realmId);
    }

    private static String derivedAdminEmail(String realmId) {
        return "admin-" + realmId.toLowerCase(Locale.ROOT) + "@t10.local";
    }

    /** Whether idUser is this realm's auto-created administrator. */
    public static boolean isBootstrapAdmin(String realmId, String idUser) {
        if (realmId == null || idUser == null || !AppContext.isInitialized()) {
            return false;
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
        for (AppConfig realmConfig : AppContext.get().getAllConfigs().values()) {
            ensureAdminAccount(realmConfig);
            ensureDevRole(realmConfig);
        }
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
                    LogAPI.info("AdminAccountBootstrap", "[T10] DEV role granted to the primary account of realm ["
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

        String idUser;
        try {
            Optional<String> registered = Admin.registerAdminAccount(realmId, adminEmail, ADMIN_USERNAME, initialPassword);
            if (registered.isEmpty()) {
                LogAPI.warn("AdminAccountBootstrap", "[T10] Admin account bootstrap skipped for realm [" + realmId + "]: unexpected registration failure.");
                return;
            }
            idUser = registered.get();
        } catch (IllegalArgumentException e) {
            LogAPI.warn("AdminAccountBootstrap", "[T10] Admin account bootstrap skipped for realm [" + realmId + "]: " + e.getMessage());
            return;
        }
        Roles.addRole(realmId, idUser, Role.USER);
        // No rescue keys here: the creation ordered them, and the first login hands them over.
        persistAdminAccountInfo(realmId, idUser, adminEmail, initialPassword);
        printInitialCredentials(realmId, adminEmail, initialPassword);
    }

    /**
     * Persists the bootstrap admin account info in plaintext JSON (atomic write via LocalFiles).
     */
    private static void persistAdminAccountInfo(String realmId, String idUser, String adminEmail,
                                                String initialPassword) {
        BootstrapAdminInfo info = new BootstrapAdminInfo(idUser, realmId, adminEmail, initialPassword);
        LocalFiles.writeObjectFormatXML(CommonDir.adminAccountConf, realmId, info);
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
