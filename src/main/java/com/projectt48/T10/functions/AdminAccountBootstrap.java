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
 * Automatically creates an admin account on a realm's very first startup (no user registered
 * yet, cf. User.isFirstRun). Called after all realms are registered in AppContext (see
 * AppLifecycleObserver.initialize()).
 * <p>
 * Credentials are printed to the console on that first startup AND persisted in plaintext JSON
 * (CommonDir.adminAccountConf / &lt;realmId&gt;.json) — a deliberate choice, see the security
 * warning on InfoAdminUser. This file contains a plaintext password and rescue keys; it must be
 * protected at the filesystem level.
 */
public final class AdminAccountBootstrap {

    private static final String ADMIN_USERNAME = "admin";

    // Programmatic switch, deliberately NOT exposed in the admin panel and NOT readable from a
    // system property: a host that provisions its own administrators turns the bootstrap account
    // off from its own startup code, and nothing reachable from a browser can turn it back on.
    // Surfacing it in the panel would mean an attacker who reached the panel could re-enable an
    // account whose password sits in plaintext in the admin config file.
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
     * <p>
     * Covers both halves, so the setting holds whatever state the database is already in: no
     * bootstrap account is created on realms that don't have one yet, and any that already exists
     * is refused at login (see {@link #isBootstrapAdmin}). Call it before register()/run() to
     * prevent the account from ever existing; calling it later neutralizes the existing one.
     */
    public static void setEnabled(boolean enabled) {
        bootstrapAdminEnabled = enabled;
    }

    /**
     * The address this realm's bootstrap admin uses: the host-configured one
     * (AppConfig#withAdminEmail) when present, otherwise a per-realm derived default.
     * <p>
     * The derived form is realm-dependent by construction, so leaving it to the default gives
     * every realm a distinct global identity — which is precisely why a host wanting ONE
     * administrator across several realms must configure the same address on each of them.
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

    /**
     * Whether idUser is this realm's auto-created administrator. Used by the login paths to
     * enforce the switch on an account that already exists — matching on the derived email rather
     * than a flag, so it stays correct for accounts created before the switch existed.
     */
    public static boolean isBootstrapAdmin(String realmId, String idUser) {
        if (realmId == null || idUser == null || !AppContext.isInitialized()) {
            return false;
        }
        String email = AppContext.get().getUserService().email(idUser);
        return email != null && email.equalsIgnoreCase(bootstrapAdminEmail(realmId));
    }

    /**
     * Iterates all realms currently registered in AppContext and creates an admin account for
     * each one that has no users yet.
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

    /**
     * Gives the bootstrap administrator the {@link Role#DEV} role, on every start.
     * <p>
     * On every start, not only at creation, because the role arrived after the account did: an
     * installation upgrading to this version has a primary account that predates DEV, and without
     * this nobody could reach the developer panel — the one panel that holds the database target.
     * <p>
     * That it re-applies also means the role cannot be taken away from the browser: an
     * administrator who removes it gets it back at the next start. That is deliberate. This account
     * is the one the person installing the application receives, and an installation with no
     * developer access is an installation nobody can repair. A host that wants none disables the
     * bootstrap account entirely ({@link #setEnabled(boolean)}), which is a decision taken in code,
     * where this kind of decision belongs.
     */
    static void ensureDevRole(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        if (realmConfig.isTechnicalRealm() || !bootstrapAdminEnabled) {
            return;
        }
        Accounts.idUserForRescue(realmId, bootstrapAdminEmail(realmId))
                .map(RecordIdUser::idUser)
                // The address alone proves nothing. It is predictable — admin-<realm>@t10.local, or the one
                // configured — and once the bootstrap account is gone, anybody may register it on a realm
                // open to sign-ups, to be handed developer access (database target included) at the next
                // start. The bootstrap account is created ADMIN: an account holding the address without
                // that role is somebody else's.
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

        // A technical realm (T10's internal fallback — see AppConfig#isTechnicalRealm) exists
        // only to anchor @AccountRealm resolution: it has login disabled and is hidden from the
        // admin panel, so an admin account there was unusable by construction — credentials
        // generated, printed to console and persisted in plaintext JSON for an account nobody
        // could ever log into.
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
        // 20 characters, or this realm's minimum if it asks for more — one generator, obeying the
        // realm's own rule (see Password#generate).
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

    /**
     * Persists the bootstrap admin account info in plaintext JSON (atomic write via utilSave).
     * SECURITY WARNING: unlike the rest of the module (hashed passwords, hashed rescue keys,
     * TOTP secret encrypted via GlobalEncryptCipher, DB password encrypted via SecretCipher),
     * this file holds the password AND rescue keys in plaintext. A deliberate choice — must be
     * protected via filesystem permissions.
     */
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
