package com.projectt48.T10.functions;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.InfoAdminUser;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.logFacility.LogAPI;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Automatically creates an admin account on a realm's very first startup (no user registered yet,
 * cf.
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
     * one that has no users yet.
     */
    public static void ensureAdminAccounts() {
        if (!AppContext.isInitialized()) {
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
                .map(RecordIdUser::idUser)
                // The address alone proves nothing.
                .filter(idUser -> Roles.hasRole(realmId, idUser, Role.ADMIN))
                .filter(idUser -> !Roles.hasRole(realmId, idUser, Role.DEV))
                .ifPresent(idUser -> {
                    Roles.addRole(realmId, idUser, Role.DEV);
                    LogAPI.info("AdminAccountBootstrap", "[T10] Rôle DEV accordé au compte primaire du realm ["
                            + realmId + "] — accès au panel développeur (cible de base, transfert, "
                            + "déclaration du realm).");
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
        String initialPassword = Password.generate(realmId, 20);

        String idUser;
        try {
            Optional<String> registered = Admin.registerAdminAccount(realmId, adminEmail, ADMIN_USERNAME, initialPassword);
            if (registered.isEmpty()) {
                LogAPI.warn("AdminAccountBootstrap", "[T10] Bootstrap du compte admin ignoré pour le realm [" + realmId + "] : échec inattendu de l'inscription.");
                return;
            }
            idUser = registered.get();
        } catch (IllegalArgumentException e) {
            LogAPI.warn("AdminAccountBootstrap", "[T10] Bootstrap du compte admin ignoré pour le realm [" + realmId + "] : " + e.getMessage());
            return;
        }
        Roles.addRole(realmId, idUser, Role.USER);
        List<String> rescueKeys = RescueKeys.regenerateRescueKeys(realmId, idUser);

        persistAdminAccountInfo(realmId, idUser, adminEmail, initialPassword, rescueKeys);
        printInitialCredentials(realmId, adminEmail, initialPassword);
    }

    /** Persists the bootstrap admin account info in plaintext JSON (atomic write via utilSave). */
    private static void persistAdminAccountInfo(String realmId, String idUser, String adminEmail,
                                                String initialPassword, List<String> rescueKeys) {
        InfoAdminUser info = new InfoAdminUser(idUser, realmId, adminEmail, initialPassword, rescueKeys);
        utilSave.writeObjectFormatXML(CommonDir.adminAccountConf, realmId, info);
    }

    private static void printInitialCredentials(String realmId, String adminEmail, String initialPassword) {
        StringBuilder builder = new StringBuilder();

        builder.append("\n========================================================");
        builder.append("\n   COMPTE ADMINISTRATEUR INITIAL CRÉÉ — REALM : " + realmId);
        builder.append("\n========================================================");
        builder.append("\nEmail        : " + adminEmail);
        builder.append("\n⚠️  le mot de passe est disponible en clair dans le fichier de");
        builder.append("\n   configuration admin (" + CommonDir.adminAccountConf.getValue() + ") : protégez ce");
        builder.append("\n   fichier au niveau du système de fichiers, puis changez ce mot de");
        builder.append("\n   passe dès la première connexion.");
        builder.append("\n========================================================\n");

        System.out.println(builder);
    }

}
