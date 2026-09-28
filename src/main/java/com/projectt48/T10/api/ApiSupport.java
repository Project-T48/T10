package com.projectt48.T10.api;

import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.records.*;
import com.projectt48.T10.security.KillSwitch;
import jakarta.servlet.http.HttpSession;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ApiSupport {

    private static final ExecutorService CALLBACK_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    // Global callback registries (no session/realm scoping at registration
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
     * Asks the application and waits, unlike the notifications above: returning without throwing is
     * its agreement.
     *
     * @return false when a listener threw
     */
    static boolean hostAgrees(String realmId, String idUser, PendingOrderType type) {
        try {
            switch (type) {
                case exportData -> {
                    for (T10Callbacks.DataExportRequestedListener listener : DATA_EXPORT_LISTENERS) {
                        listener.onDataExportRequested(realmId, idUser);
                    }
                }
                // An identity erasure asks this once per realm it covers (see Rgpd#eraseIdentity).
                case eraseAccount -> {
                    for (T10Callbacks.AccountErasureRequestedListener listener : ACCOUNT_ERASURE_LISTENERS) {
                        listener.onAccountErasureRequested(realmId, idUser);
                    }
                }
                default -> {
                }
            }
            return true;
        } catch (Exception refused) {
            LogAPI.warn("ApiSupport", "[T10] Ordre " + type + " refusé par l'application sur " + realmId
                    + " pour " + idUser + " : " + refused + ". Conservé pour la prochaine connexion.");
            return false;
        }
    }

    static PublicUserInfo buildPublicUserInfo(String realmId, String idUser) {
        String username = AppContext.get().getUserService().username(realmId, idUser);
        Set<Role> roles = AppContext.get().getRoleService().getRoles(realmId, idUser);

        UserSettings settings = AppContext.get().getUserSettingService().getUserSetting(idUser);

        boolean darkTheme = AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(realmId).isDarkTheme());
        Locale language = settings != null ? settings.language() : null;

        boolean registrationComplete = AppContext.get().getRegistrationStepService().isUsable(realmId, idUser);

        return new PublicUserInfo(idUser, realmId, username, roles, darkTheme, language, registrationComplete);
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
        // saying the address is unverified, it is saying it does not report on that.
        return !saysAnythingAboutVerification(config, claims) || isEmailVerified(config, claims);
    }

    /**
     * What an identity provider's address comes to on this realm: its account, found or just
     * created, or a registration left waiting (Accounts#registerFederatedAccount).
     *
     * @return empty if the realm takes no sign-ups or the installation is switched off
     */
    static Optional<FederatedArrival> resolveOrCreateFederatedAccount(String realmId, String email,
                                                                      Map<String, Object> claims,
                                                                      OidcProviderConfig config) {
        Optional<UserId> existing = Accounts.idUserForRescue(realmId, email);
        if (existing.isPresent()) {
            return Optional.of(new FederatedArrival(existing.get().idUser()));
        }

        String baseUsername = deriveUsername(email, claims, config);
        String username = baseUsername;
        int suffix = 1;
        while (Accounts.existsByUsername(realmId, username)) {
            username = baseUsername + (++suffix);
        }

        return Accounts.registerFederatedAccount(realmId, email, username, RandomText.password(realmId, 32))
                // A refusal still standing on this address keeps it out, provider or not.
                .filter(request -> !request.isRejected())
                .map(request -> new FederatedArrival(request.idUserIfCreated().orElse(null)));
    }

    /** @param idUser the account, or {@code null} while its registration waits */
    record FederatedArrival(String idUser) {
        boolean waiting() {
            return idUser == null;
        }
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
     */
    @SuppressWarnings("unchecked")
    static List<PendingOrderType> ordersReady(HttpSession session, String realmId) {
        if (session == null) {
            return List.of();
        }
        Object marked = session.getAttribute(ORDERS_READY + "_" + realmId);
        return marked instanceof List<?> list ? List.copyOf((List<PendingOrderType>) list) : List.of();
    }

    /**
     * Set at the login that found orders ready, taken by the first page shown (ReadyOrdersPopup).
     */
    private static final String ORDERS_TO_OFFER = "T10_ORDERS_TO_OFFER";

    static void markOrdersToOffer(HttpSession session, String realmId, boolean any) {
        if (session == null) {
            return;
        }
        if (any) {
            session.setAttribute(ORDERS_TO_OFFER + "_" + realmId, Boolean.TRUE);
        } else {
            session.removeAttribute(ORDERS_TO_OFFER + "_" + realmId);
        }
    }

    static boolean takeOrdersToOffer(HttpSession session, String realmId) {
        if (session == null || session.getAttribute(ORDERS_TO_OFFER + "_" + realmId) == null) {
            return false;
        }
        session.removeAttribute(ORDERS_TO_OFFER + "_" + realmId);
        return true;
    }

    /** Forgets one order for this session, once it has actually been carried out. */
    static void forgetOrderReady(HttpSession session, String realmId, PendingOrderType type) {
        List<PendingOrderType> left = ordersReady(session, realmId).stream()
                .filter(ready -> ready != type)
                .toList();
        markOrdersReady(session, realmId, left);
    }

    /** The account this session just committed, which it may sign in without asking again. */
    private static final String JUST_REGISTERED = "T10_JUST_REGISTERED";

    /** Long enough to read the summary, short enough that a browser left open does not keep it. */
    private static final long JUST_REGISTERED_MILLIS = 15 * 60 * 1000L;

    private record JustRegistered(String idUser, long at) implements java.io.Serializable {
    }

    static void rememberJustRegistered(HttpSession session, String realmId, String idUser) {
        if (session != null && idUser != null) {
            session.setAttribute(JUST_REGISTERED + "_" + realmId, new JustRegistered(idUser, System.currentTimeMillis()));
        }
    }

    /** The account just committed on that realm, once: taking it forgets it. */
    static Optional<String> takeJustRegistered(HttpSession session, String realmId) {
        if (session == null) {
            return Optional.empty();
        }
        Object remembered = session.getAttribute(JUST_REGISTERED + "_" + realmId);
        session.removeAttribute(JUST_REGISTERED + "_" + realmId);
        if (remembered instanceof JustRegistered just
                && System.currentTimeMillis() - just.at() <= JUST_REGISTERED_MILLIS) {
            return Optional.of(just.idUser());
        }
        return Optional.empty();
    }

    /**
     * The identifier T10 would give an account created from these claims — visible for the probe.
     */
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
