package com.projectt48.T10.api;

import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.*;
import com.projectt48.T10.security.KillSwitch;
import jakarta.servlet.http.HttpSession;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


/**
 * Support interne du paquet api : registres de callbacks, notifications et helpers partages par
 * les douze classes d'API.
 *
 * <p>Package-private et non exporte : ce n'est plus une facade. Les points d'entree publics sont
 * Auth, Accounts, Otp, RescueKeys, Passkeys, Oidc, Roles, Realms, Admin, Prefs, Rgpd et Events.
 * Ce qui vit ici est ce que plusieurs d'entre elles partagent et qui ne doit pas devenir public.
 */
final class ApiSupport {

    // Shared executor for all callbacks: one consistent execution model. Virtual threads suit
    // short, potentially I/O-bound host callbacks (no pool sizing needed, cheap even under
    // bursts, e.g. LoginFailureListener/AccountLockedListener during a brute-force attack) and
    // are daemon by default, so they never block JVM shutdown.
    private static final ExecutorService CALLBACK_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    // Global callback registries (no session/realm scoping at registration — realmId is passed
    // per invocation instead). CopyOnWriteArrayList: registration is rare, invocation frequent.
    static final List<T10Callbacks.UserRegisteredListener> USER_REGISTERED_LISTENERS = new CopyOnWriteArrayList<>();
    static final List<T10Callbacks.LoginSuccessListener> LOGIN_SUCCESS_LISTENERS = new CopyOnWriteArrayList<>();
    static final List<T10Callbacks.RoleChangedListener> ROLE_CHANGED_LISTENERS = new CopyOnWriteArrayList<>();
    static final List<T10Callbacks.LoginFailureListener> LOGIN_FAILURE_LISTENERS = new CopyOnWriteArrayList<>();
    static final List<T10Callbacks.AccountLockedListener> ACCOUNT_LOCKED_LISTENERS = new CopyOnWriteArrayList<>();

    private ApiSupport() {
        // static facade, not instantiable
    }

    static void fireUserRegistered(String realmId, PublicUserInfo user) {
        for (T10Callbacks.UserRegisteredListener listener : USER_REGISTERED_LISTENERS) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    listener.onUserRegistered(realmId, user);
                } catch (Exception e) {
                    LogAPI.warn("ApiSupport", "[T10] Callback onUserRegistered en erreur (ignoré) : " + e);
                }
            });
        }
    }

    static void fireLoginSuccess(String realmId, PublicUserInfo user) {
        for (T10Callbacks.LoginSuccessListener listener : LOGIN_SUCCESS_LISTENERS) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    listener.onLoginSuccess(realmId, user);
                } catch (Exception e) {
                    LogAPI.warn("ApiSupport", "[T10] Callback onLoginSuccess en erreur (ignoré) : " + e);
                }
            });
        }
    }

    static void fireRoleChanged(String realmId, String idUser, Set<Role> previousRoles, Set<Role> newRoles) {
        for (T10Callbacks.RoleChangedListener listener : ROLE_CHANGED_LISTENERS) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    listener.onRoleChanged(realmId, idUser, previousRoles, newRoles);
                } catch (Exception e) {
                    LogAPI.warn("ApiSupport", "[T10] Callback onRoleChanged en erreur (ignoré) : " + e);
                }
            });
        }
    }

    static void fireLoginFailure(String realmId, String identifier) {
        for (T10Callbacks.LoginFailureListener listener : LOGIN_FAILURE_LISTENERS) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    listener.onLoginFailure(realmId, identifier);
                } catch (Exception e) {
                    LogAPI.warn("ApiSupport", "[T10] Callback onLoginFailure en erreur (ignoré) : " + e);
                }
            });
        }
    }

    static void fireAccountLocked(String realmId, String identifier, long retryAfterSeconds) {
        for (T10Callbacks.AccountLockedListener listener : ACCOUNT_LOCKED_LISTENERS) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    listener.onAccountLocked(realmId, identifier, retryAfterSeconds);
                } catch (Exception e) {
                    LogAPI.warn("ApiSupport", "[T10] Callback onAccountLocked en erreur (ignoré) : " + e);
                }
            });
        }
    }

    static PublicUserInfo buildPublicUserInfo(String realmId, String idUser) {
        String username = AppContext.get().getUserService().username(realmId, idUser);
        Set<Role> roles = AppContext.get().getRoleService().getRoles(realmId, idUser);

        UserSettingRecord settings = AppContext.get().getUserSettingService().getUserSetting(idUser);
        // Theme read by its own key rather than off the record, so this agrees with what the
        // screens actually display (PreferenceByContext#isDarkTheme): a user who saved only a
        // language has made no theme choice, and the realm's own value is the answer.
        boolean darkTheme = AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(realmId).isDarkTheme());
        Locale language = settings != null ? settings.language() : null;

        return new PublicUserInfo(idUser, realmId, username, roles, darkTheme, language);
    }

    /**
     * True when this login must be refused because it targets a bootstrap admin account the host
     * has switched off. Checked wherever a session would otherwise be granted, so the switch holds
     * regardless of which credential the account presents.
     */
    static boolean isDisabledBootstrapAdmin(String realmId, String idUser) {
        return !AdminAccountBootstrap.isEnabled() && AdminAccountBootstrap.isBootstrapAdmin(realmId, idUser);
    }

    /**
     * Single exit for every authentication path while the operator kill switch is engaged (see
     * KillSwitch). Refuses before touching credentials, the rate limiter or the database: the
     * point of the switch is that this build does not authenticate, so it must not reach code
     * whose flaw is the reason it was engaged.
     * <p>
     * Logged with the operation and the operator's reason so the trail shows what was turned away
     * and why; the caller only ever receives SystemDisabled, which carries neither.
     */
    static AuthResult refuseBecauseDisabled(String realmId, String operation) {
        LogAPI.warn("ApiSupport", "[T10] " + operation + " refusé sur " + realmId
                + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY
                + ") — raison : " + KillSwitch.reason());
        return new AuthResult.SystemDisabled();
    }

    static String webAuthnChallengeKey(String realmId, String purpose) {
        return "T10_WEBAUTHN_CHALLENGE_" + purpose + "_" + realmId;
    }

    /**
     * True only if the claims explicitly assert email_verified=true. Absent or false is treated
     * as unverified (fail closed) — see emailTrustedEnough() for how this combines with the
     * per-provider requireEmailVerified policy.
     */
    static boolean isEmailVerified(Map<String, Object> claims) {
        Object verified = claims.get("email_verified");
        return Boolean.TRUE.equals(verified) || "true".equalsIgnoreCase(String.valueOf(verified));
    }

    /**
     * Combines the raw email_verified claim with the provider's own requireEmailVerified policy
     * (set by the admin in OidcConnector — see OidcProviderConfig#requireEmailVerified).
     * <p>
     * Not all conformant OIDC providers emit email_verified at all — it's optional per spec, and
     * several self-hosted/test IdPs simply never send it even for genuinely verified accounts.
     * requireEmailVerified=true (default, strict): the claim must be explicitly true — absent or
     * false is rejected, same as before this policy existed.
     * requireEmailVerified=false (admin explicitly trusts this provider): a claim that's present
     * is still honored as-is (an explicit false still rejects — a provider that HAS an opinion
     * and says "not verified" is never overridden) — only an ABSENT claim is let through, on the
     * basis that the admin already vetted this specific provider as trustworthy.
     */
    static boolean emailTrustedEnough(OidcProviderConfig config, Map<String, Object> claims) {
        if (config.requireEmailVerified()) {
            return isEmailVerified(claims);
        }
        return !claims.containsKey("email_verified") || isEmailVerified(claims);
    }

    /**
     * Reuses the existing idUser if this email is already registered on this realm; otherwise
     * creates a new federated account with a random opaque password (never transmitted or
     * usable — a federated account only authenticates via handleOidcCallback()), just to
     * satisfy registerAccount()'s NOT NULL/Password.isValid() constraint. Returns empty if
     * self-registration is disabled on this realm for a still-unknown email (same guard as
     * registerAccount()).
     */
    static Optional<String> resolveOrCreateFederatedAccount(String realmId, String email, Map<String, Object> claims) {
        Optional<RecordIdUser> existing = Accounts.idUserForRescue(realmId, email);
        if (existing.isPresent()) {
            return Optional.of(existing.get().idUser());
        }

        String baseUsername = deriveUsername(email, claims);
        String username = baseUsername;
        int suffix = 1;
        while (Accounts.existsByUsername(realmId, username)) {
            username = baseUsername + (++suffix);
        }

        // Against the realm's own rule, not a hardcoded one: registerAccount() judges by that rule,
        // so a realm that tightened it would otherwise have its federated logins refused at the
        // one moment nobody is watching — see Password#generate.
        return Accounts.registerAccount(realmId, email, username, Password.generate(realmId, 32));
    }

    private static String deriveUsername(String email, Map<String, Object> claims) {
        Object preferredUsername = claims.get("preferred_username");
        if (preferredUsername instanceof String s && !s.isBlank()) {
            return s;
        }
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email;
    }

    static OidcProviderConfig requireOidcProvider(String realmId, String providerId) {
        return AppContext.get().getOidcProvider(realmId, providerId)
                .orElseThrow(() -> new IllegalStateException(
                        "[T10] Aucun fournisseur OIDC '" + providerId + "' enregistré pour le realm " + realmId
                                + " — voir AppContext.registerOidcProvider()."));
    }

    static String oidcStateKey(String realmId, String providerId) {
        return "T10_OIDC_STATE_" + realmId + "_" + providerId;
    }

    // ===== Internal utility =====

    static SecurityContext securityContext(String realmId, HttpSession session) {
        AppConfig config = AppContext.get().getConfig(realmId);
        return SecurityContext.getHttp(session, config, realmId);
    }

}
