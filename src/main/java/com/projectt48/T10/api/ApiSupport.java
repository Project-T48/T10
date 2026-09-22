package com.projectt48.T10.api;

import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.PendingOrderType;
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


final class ApiSupport {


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

    static final List<T10Callbacks.DataExportRequestedListener> DATA_EXPORT_LISTENERS = new CopyOnWriteArrayList<>();
    static final List<T10Callbacks.AccountErasureRequestedListener> ACCOUNT_ERASURE_LISTENERS = new CopyOnWriteArrayList<>();

    /**
     * Tells the application, and waits — the opposite of the five above, on purpose.
     * <p>
     * Those are notifications: they run on another thread and a listener that throws is logged and
     * forgotten, because nothing depends on them. These two are <b>obligations</b>: what the
     * application does with them is half the work, so its answer is part of the transaction. It runs
     * here, on this thread, while the person waits, and returning without throwing is what says the
     * work is done.
     * <p>
     * No listener means nothing to wait for, so an application that registers none is taken to have
     * nothing to add or erase — which is what keeps every existing host working unchanged.
     *
     * @return whether every listener agreed; false leaves the order in place for the next connection
     */
    static boolean fireAndAwait(String realmId, String idUser, PendingOrderType type) {
        try {
            switch (type) {
                case exportData -> {
                    for (T10Callbacks.DataExportRequestedListener listener : DATA_EXPORT_LISTENERS) {
                        listener.onDataExportRequested(realmId, idUser);
                    }
                }
                case eraseAccount -> {
                    for (T10Callbacks.AccountErasureRequestedListener listener : ACCOUNT_ERASURE_LISTENERS) {
                        listener.onAccountErasureRequested(realmId, idUser);
                    }
                }
                default -> {
                    return true;
                }
            }
            return true;
        } catch (Exception refused) {
            LogAPI.warn("ApiSupport", "[T10] L'application a refusé l'ordre " + type + " sur " + realmId
                    + " pour l'identité " + idUser + " : " + refused
                    + ". L'ordre est conservé pour la prochaine connexion.");
            return false;
        }
    }

    static PublicUserInfo buildPublicUserInfo(String realmId, String idUser) {
        String username = AppContext.get().getUserService().username(realmId, idUser);
        Set<Role> roles = AppContext.get().getRoleService().getRoles(realmId, idUser);

        UserSettingRecord settings = AppContext.get().getUserSettingService().getUserSetting(idUser);

        boolean darkTheme = AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(realmId).isDarkTheme());
        Locale language = settings != null ? settings.language() : null;

        boolean registrationComplete = AppContext.get().getRegistrationSteps().isUsable(realmId, idUser);

        return new PublicUserInfo(idUser, realmId, username, roles, darkTheme, language, registrationComplete);
    }

    /**
     * Whether the account a session already holds proves itself again: its password, and its one-time
     * code when it has a second factor.
     * <p>
     * What a session is allowed to do and what the person in front of it can prove are two different
     * questions. Anything that would hand over the means to act later — a fresh set of rescue keys —
     * asks the second one, so a session left open, or taken, is not a way of getting them.
     * <p>
     * The second factor is checked through the same path a login uses, so its brute-force counter and
     * its single-use rule apply here as well.
     * <p>
     * Which is also why {@link TooManyAttemptsException} comes back out rather than reading as a
     * wrong password: one mistyped password arms the progressive delay, so the very next attempt is
     * refused however right it is. Told apart, that is a wait; folded into "refused", it is somebody
     * concluding they no longer know their own password — and typing it again, which is what
     * actually locks the account.
     */
    static boolean provesItsOwnAccount(String realmId, String idUser, String password, String otpCode) {
        if (password == null || password.isBlank()) {
            return false;
        }
        String email = AppContext.get().getUserService().email(idUser);
        if (email.isBlank()) {
            return false;
        }
        try {
            if (AppContext.get().getUserService().authenticate(realmId, email, password)
                    .filter(connect -> idUser.equals(connect.idUser()))
                    .isEmpty()) {
                return false;
            }
        } catch (RealmLoginDisabledException refused) {
            return false;
        }
        if (!AppContext.get().getUserService().isUseOtp(realmId, idUser)) {
            return true;
        }
        return otpCode != null && !otpCode.isBlank()
                && AppContext.get().getUserService().verify2FaCode(realmId, idUser, otpCode) != null;
    }

    /**
     * The account this session holds on this realm, refusing outright when there is none.
     *
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    static String requireOwnAccount(String realmId, HttpSession session, String operation) {
        SecurityContext context = securityContext(realmId, session);
        String idUser = context.getUserId();
        if (!context.isAuthenticated() || idUser == null) {
            throw new IllegalArgumentException("[T10] " + operation + " refusé : la session n'est pas connectée au realm "
                    + realmId + ".");
        }
        return idUser;
    }

    /**
     * Spends one of the rescue keys of the account this session holds on this realm.
     * <p>
     * Single use: the key is consumed whether or not what follows succeeds, which is why callers
     * check what can fail before getting here.
     * <p>
     * <b>What this is for.</b> A session proves who opened it, once, and then stays open. Anything
     * that outlives the session — a credential minted, a name others will see, an access taken away
     * — is a decision, and a decision asks for something the person has rather than something the
     * browser kept. Which is also why regenerating a set of keys asks the account to prove itself
     * again ({@link RescueKeys#regenerateRescueKeys(String, String, String, boolean, HttpSession)}):
     * without that, this whole guard would rest on an open session.
     *
     * @throws IdentityProofRefusedException the key is wrong, already spent, or absent
     */
    static void requireRescueKey(String realmId, HttpSession session, String rescueKey, String operation) {
        String idUser = securityContext(realmId, session).getUserId();
        if (rescueKey == null || rescueKey.isBlank()
                || !AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, rescueKey, true)) {
            LogAPI.warn("ApiSupport", "[T10] " + operation + " refusé sur " + realmId
                    + " : clé de secours invalide.");
            throw new IdentityProofRefusedException();
        }
    }

    static boolean isDisabledBootstrapAdmin(String realmId, String idUser) {
        return !AdminAccountBootstrap.isEnabled() && AdminAccountBootstrap.isBootstrapAdmin(realmId, idUser);
    }

    static AuthResult refuseBecauseDisabled(String realmId, String operation) {
        LogAPI.warn("ApiSupport", "[T10] " + operation + " refusé sur " + realmId
                + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY
                + ") — raison : " + KillSwitch.reason());
        return new AuthResult.SystemDisabled();
    }

    static String webAuthnChallengeKey(String realmId, String purpose) {
        return "T10_WEBAUTHN_CHALLENGE_" + purpose + "_" + realmId;
    }

    /** The address this provider sent, under whichever name it uses — see OidcProviderConfig. */
    static String emailOf(OidcProviderConfig config, Map<String, Object> claims) {
        Object value = OidcProviderConfig.firstPresent(claims, config.emailClaims());
        return (value == null) ? null : value.toString();
    }

    static boolean isEmailVerified(OidcProviderConfig config, Map<String, Object> claims) {
        Object verified = OidcProviderConfig.firstPresent(claims, config.emailVerifiedClaims());
        return Boolean.TRUE.equals(verified) || "true".equalsIgnoreCase(String.valueOf(verified));
    }

    /** Whether the provider said anything at all about the address having been verified. */
    static boolean saysAnythingAboutVerification(OidcProviderConfig config, Map<String, Object> claims) {
        return config.emailVerifiedClaims().stream().anyMatch(claims::containsKey);
    }

    static boolean emailTrustedEnough(OidcProviderConfig config, Map<String, Object> claims) {
        if (config.requireEmailVerified()) {
            return isEmailVerified(config, claims);
        }
        // Silence is accepted, a "false" is not: a provider that never mentions verification is not
        // saying the address is unverified, it is saying it does not report on that. One that does
        // report, and reports false, has been asked and answered.
        return !saysAnythingAboutVerification(config, claims) || isEmailVerified(config, claims);
    }


    static Optional<String> resolveOrCreateFederatedAccount(String realmId, String email, Map<String, Object> claims,
                                                            OidcProviderConfig config) {
        Optional<RecordIdUser> existing = Accounts.idUserForRescue(realmId, email);
        if (existing.isPresent()) {
            return Optional.of(existing.get().idUser());
        }

        String baseUsername = deriveUsername(email, claims, config);
        String username = baseUsername;
        int suffix = 1;
        while (Accounts.existsByUsername(realmId, username)) {
            username = baseUsername + (++suffix);
        }

        return Accounts.registerFederatedAccount(realmId, email, username, Password.generate(realmId, 32));
    }

    /** The name the provider sent, under whichever claim it uses; the address otherwise. */
    private static String deriveUsername(String email, Map<String, Object> claims, OidcProviderConfig config) {
        Object preferredUsername = OidcProviderConfig.firstPresent(claims, config.usernameClaims());
        if (preferredUsername != null && !preferredUsername.toString().isBlank()) {
            return preferredUsername.toString();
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

    /** Marks an attempt as a probe: the return must show its claims, not open a session. */
    static String oidcProbeKey(String realmId, String providerId) {
        return "T10_OIDC_PROBE_" + realmId + "_" + providerId;
    }

    /** Where a probe leaves what it found, for the screen that asked for it. */
    static final String OIDC_PROBE_RESULT = "T10_OIDC_PROBE_RESULT";

    /** Orders this session may collect, marked when it opened — see Auth#noteWaitingOrders. */
    private static final String ORDERS_READY = "T10_ORDERS_READY";

    static void markOrdersReady(HttpSession session, String realmId, List<PendingOrderType> types) {
        if (session == null) {
            return;
        }
        if (types == null || types.isEmpty()) {
            session.removeAttribute(ORDERS_READY + "_" + realmId);
            return;
        }
        session.setAttribute(ORDERS_READY + "_" + realmId, List.copyOf(types));
    }

    /**
     * What this session may collect on that realm — what was waiting when it opened, and nothing
     * placed since.
     * <p>
     * Reading does not clear it: an order is given up when it has been carried out, and a screen
     * that reads the list and then fails to show anything must not have spent the reconnection.
     */
    @SuppressWarnings("unchecked")
    static List<PendingOrderType> ordersReady(HttpSession session, String realmId) {
        if (session == null) {
            return List.of();
        }
        Object marked = session.getAttribute(ORDERS_READY + "_" + realmId);
        return marked instanceof List<?> list ? List.copyOf((List<PendingOrderType>) list) : List.of();
    }

    /** Forgets one order for this session, once it has actually been carried out. */
    static void forgetOrderReady(HttpSession session, String realmId, PendingOrderType type) {
        List<PendingOrderType> left = ordersReady(session, realmId).stream()
                .filter(ready -> ready != type)
                .toList();
        markOrdersReady(session, realmId, left);
    }

    /** The identifier T10 would give an account created from these claims — visible for the probe. */
    static String usernameFor(OidcProviderConfig config, String email, Map<String, Object> claims) {
        if (email == null) {
            return null;
        }
        return deriveUsername(email, claims, config);
    }

    // ===== Internal utility =====

    static SecurityContext securityContext(String realmId, HttpSession session) {
        AppConfig config = AppContext.get().getConfig(realmId);
        return SecurityContext.getHttp(session, config, realmId);
    }

}
