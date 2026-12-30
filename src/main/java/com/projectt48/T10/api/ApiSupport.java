package com.projectt48.T10.api;

import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.mail.SecurityAlerts;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.db.OidcProviderDataBase;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.exceptions.*;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.records.*;
import com.projectt48.T10.security.KillSwitch;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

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

    /** The account just created, built for the listeners only — none registered, nothing read. */
    static void fireUserRegistered(String realmId, String idUser) {
        if (!USER_REGISTERED_LISTENERS.isEmpty()) {
            PublicUserInfo user = buildPublicUserInfo(realmId, idUser);
            fire(USER_REGISTERED_LISTENERS, "onUserRegistered", listener -> listener.onUserRegistered(realmId, user));
        }
    }

    /** The account just signed in, built for the listeners only — none registered, nothing read. */
    static void fireLoginSuccess(String realmId, String idUser) {
        if (!LOGIN_SUCCESS_LISTENERS.isEmpty()) {
            PublicUserInfo user = buildPublicUserInfo(realmId, idUser);
            fire(LOGIN_SUCCESS_LISTENERS, "onLoginSuccess", listener -> listener.onLoginSuccess(realmId, user));
        }
    }

    static void fireRoleChanged(String realmId, String idUser, Set<String> previousRoleIds, Set<String> newRoleIds) {
        if (previousRoleIds.equals(newRoleIds)) {
            return;
        }
        fire(ROLE_CHANGED_LISTENERS, "onRoleChanged", listener -> listener.onRoleChanged(realmId, idUser,
                Set.copyOf(previousRoleIds), Set.copyOf(newRoleIds)));
    }

    static void fireLoginFailure(String realmId, LoginAttempt attempt) {
        SecurityAlerts.loginFailed(realmId, attempt.idUser());
        fire(LOGIN_FAILURE_LISTENERS, "onLoginFailure", listener -> listener.onLoginFailure(realmId, attempt));
    }

    static void fireAccountLocked(String realmId, LoginAttempt attempt, long retryAfterSeconds) {
        fire(ACCOUNT_LOCKED_LISTENERS, "onAccountLocked",
                listener -> listener.onAccountLocked(realmId, attempt, retryAfterSeconds));
    }

    /** Each listener told on the callback thread, one that throws ignored. */
    private static <L> void fire(List<L> listeners, String callback, Consumer<L> call) {
        for (L listener : listeners) {
            CALLBACK_EXECUTOR.submit(() -> {
                try {
                    call.accept(listener);
                } catch (Exception e) {
                    LogAPI.warnFor("T10", "ApiSupport", "[T10] Callback " + callback + " failed (ignored): " + e);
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
            LogAPI.warnFor("T10", "ApiSupport", "[T10] Order " + type + " refused by the application on " + realmId
                    + " for " + idUser + ": " + refused + ". Kept for the next sign-in.");
            return false;
        }
    }

    static PublicUserInfo buildPublicUserInfo(String realmId, String idUser) {
        String username = AppContext.get().getUserService().username(realmId, idUser);
        Set<Role> roles = AppContext.get().getRoleService().getRoles(realmId, idUser);

        // Both fall back on the realm when the account saved nothing (accounts created from another
        // system have no settings row): the theme on the realm's setting, the language on the one the
        // pages would serve.
        boolean darkTheme = AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(realmId).isDarkTheme());
        Locale language = I18n.getLocale(realmId, idUser);

        boolean registrationComplete = !AppContext.get().getRegistrationStepService().hasUnansweredStep(realmId, idUser);

        return new PublicUserInfo(idUser, realmId, username, roles,
                AppContext.get().getRoleService().getRoleIds(realmId, idUser),
                AppContext.get().getRoleService().getPermissions(realmId, idUser), darkTheme, language, registrationComplete);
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
            throw new IllegalArgumentException("[T10] " + operation + " refused: the session is not signed in to realm "
                    + realmId + ".");
        }
        return idUser;
    }

    /**
     * {@link #requireOwnAccount} for what T10's arrival does (Arrival): a session held there, signed
     * in but not usable yet, is let through as well — to note its keys, collect its orders, replace
     * its password. Nothing else accepts such a session.
     *
     * @throws IllegalArgumentException the session is not signed in to this realm
     */
    static String requireArrivingAccount(String realmId, HttpSession session, String operation) {
        SecurityContext context = securityContext(realmId, session);
        String idUser = context.getUserId();
        if (!context.isSignedIn() || idUser == null) {
            throw new IllegalArgumentException("[T10] " + operation + " refused: the session is not signed in to realm "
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
            LogAPI.warnFor("T10", "ApiSupport", "[T10] " + operation + " refused on " + realmId
                    + ": invalid rescue key.");
            throw new IdentityProofRefusedException();
        }
    }

    static boolean isDisabledBootstrapAdmin(String realmId, String idUser) {
        return !AdminAccountBootstrap.isEnabled() && AdminAccountBootstrap.isBootstrapAdmin(realmId, idUser);
    }

    /**
     * A login refused, said once in T10's log whatever the way in (browser, REST, a single request)
     * — written here, by the API, never by a front. Never the address, password, code or token:
     * the realm, the means, the channel, why, and the identity when it is known.
     *
     * @param who "identity …", "unknown address", or null when the refusal names no account
     * @return {@code result}, unchanged
     */
    static AuthResult logRefusal(String realmId, String means, AuthResult result, @Nullable String who,
                                 @Nullable HttpSession session) {
        String line = refusalLine(realmId, means, result, who, session);
        if (line == null) {
            return result;
        }
        if (result instanceof AuthResult.Blocked || result instanceof AuthResult.Locked) {
            LogAPI.warnFor("T10", "Auth", line);
        } else {
            LogAPI.infoFor("T10", "Auth", line);
        }
        return result;
    }

    /** The line {@link #logRefusal} writes — null when {@code result} is not a refusal to write. */
    static @Nullable String refusalLine(String realmId, String means, AuthResult result, @Nullable String who,
                                        @Nullable HttpSession session) {
        String why = switch (result) {
            case AuthResult.InvalidCredentials ignored -> "invalid credentials";
            case AuthResult.Blocked ignored -> "account blocked";
            case AuthResult.Locked locked -> "too many attempts, retry in " + locked.retryAfterSeconds() + " s";
            case AuthResult.AwaitingValidation ignored -> "account awaiting validation";
            case AuthResult.LoginDisabled ignored -> "login switched off on this realm";
            case AuthResult.LinkRequired ignored -> "provider account not linked to a T10 account";
            // Not refusals (a step goes on), or said already (refuseBecauseDisabled).
            default -> null;
        };
        if (why == null) {
            return null;
        }
        return "[T10] Login refused on " + realmId + " (" + means + ", " + channelOf(session) + "): " + why
                + (who != null ? " — " + who : "") + ".";
    }

    /** "REST — client", "browser", or "single request" when no session is involved. */
    private static String channelOf(@Nullable HttpSession session) {
        if (session == null) {
            return "single request";
        }
        try {
            if (session.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel) {
                return channel.name() + (channel.client() != null ? " — " + channel.client() : "");
            }
        } catch (IllegalStateException invalidated) {
            // Ended meanwhile: the channel is no longer readable.
        }
        return "browser";
    }

    static AuthResult refuseBecauseDisabled(String realmId, String operation) {
        LogAPI.warnFor("T10", "ApiSupport", "[T10] " + operation + " refused on " + realmId
                + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY
                + ") — reason: " + KillSwitch.reason());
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
                                                                      OidcProviderConfig config,
                                                                      OidcIdentity identity) {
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

        return Accounts.registerFederatedAccount(realmId, email, username, RandomText.password(realmId, 32), identity)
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

    /**
     * A provider that may be used to sign in — refused when its client secret was lost from the
     * vault: cut until an administrator enters it again, never tried without it.
     */
    static OidcProviderConfig requireOidcProvider(String realmId, String providerId) {
        // The provider and the state of its secret, read together once.
        OidcProviderDataBase.Stored stored = AppContext.get().findOidcProvider(realmId, providerId)
                .orElseThrow(() -> new IllegalStateException(
                        "[T10] No OIDC provider '" + providerId + "' registered for realm " + realmId
                                + " — see AppContext.registerOidcProvider()."));
        if (stored.secretLost()) {
            throw new IllegalStateException("[T10] OIDC provider '" + providerId + "' of realm " + realmId
                    + " cannot be used: its client secret was lost from the vault. Enter it again from the "
                    + "administration screen, or register the provider again.");
        }
        if (stored.secretUnavailable()) {
            throw GlobalEncryptCipher.unavailable("The client secret of provider " + providerId);
        }
        return AppContext.get().completeOidcDiscovery(realmId, stored.config());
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

    /**
     * Marks an attempt as linking the provider to the account named (Mon compte), not as a sign-in:
     * holds that account's idUser.
     */
    static String oidcLinkingKey(String realmId, String providerId) {
        return "T10_OIDC_LINKING_" + realmId + "_" + providerId;
    }

    /** Where a linking attempt leaves how it ended, for Mon compte. */
    static String oidcLinkResultKey(String realmId) {
        return "T10_OIDC_LINK_RESULT_" + realmId;
    }

    /** The realm's last sign-in through a provider in this session (OidcSignIn). */
    static String oidcSignInKey(String realmId) {
        return "T10_OIDC_SIGN_IN_" + realmId;
    }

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
     * Set at the login that found orders ready, taken when the arrival view has offered them (Arrival).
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
        if (!hasOrdersToOffer(session, realmId)) {
            return false;
        }
        session.removeAttribute(ORDERS_TO_OFFER + "_" + realmId);
        return true;
    }

    static boolean hasOrdersToOffer(HttpSession session, String realmId) {
        return session != null && session.getAttribute(ORDERS_TO_OFFER + "_" + realmId) != null;
    }

    /**
     * Which keys this session showed to be noted (Orders#keysToNote), as a digest: the keys themselves
     * stay in the order's sealed document, never in a session a container may write to a disk.
     */
    private static final String KEYS_SHOWN = "T10_KEYS_SHOWN_";

    static void rememberKeysShown(HttpSession session, String realmId, List<String> keys) {
        if (session == null) {
            return;
        }
        if (keys == null || keys.isEmpty()) {
            session.removeAttribute(KEYS_SHOWN + realmId);
        } else {
            session.setAttribute(KEYS_SHOWN + realmId, digestOf(realmId, keys));
        }
    }

    static boolean wereKeysShown(HttpSession session, String realmId, List<String> keys) {
        return session != null && digestOf(realmId, keys).equals(session.getAttribute(KEYS_SHOWN + realmId));
    }

    private static String digestOf(String realmId, List<String> keys) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest((realmId + "\n" + String.join("\n", keys)).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Set at a password login whose password had to go: see Accounts#rotatePassword. */
    private static final String PASSWORD_EXPIRED = "T10_PASSWORD_EXPIRED";

    static void markPasswordExpired(HttpSession session, String realmId, boolean expired) {
        if (session == null) {
            return;
        }
        if (expired) {
            session.setAttribute(PASSWORD_EXPIRED + "_" + realmId, Boolean.TRUE);
        } else {
            session.removeAttribute(PASSWORD_EXPIRED + "_" + realmId);
            session.removeAttribute(ROTATION_KEY_GIVEN + "_" + realmId);
        }
    }

    static boolean isPasswordExpired(HttpSession session, String realmId) {
        return session != null && session.getAttribute(PASSWORD_EXPIRED + "_" + realmId) != null;
    }

    /** Session attribute, per realm: signed in with a second factor that has to be replaced. */
    private static final String SECOND_FACTOR_DUE = "T10_SECOND_FACTOR_DUE_";

    static void markSecondFactorDue(HttpSession session, String realmId, boolean due) {
        if (session == null) {
            return;
        }
        if (due) {
            session.setAttribute(SECOND_FACTOR_DUE + realmId, Boolean.TRUE);
        } else {
            session.removeAttribute(SECOND_FACTOR_DUE + realmId);
        }
    }

    static boolean isSecondFactorDue(HttpSession session, String realmId) {
        return session != null && session.getAttribute(SECOND_FACTOR_DUE + realmId) != null;
    }

    /** Set once a rescue key was spent on this session's password change: one key, not one per try. */
    private static final String ROTATION_KEY_GIVEN = "T10_ROTATION_KEY_GIVEN";

    static void markRotationKeyGiven(HttpSession session, String realmId) {
        session.setAttribute(ROTATION_KEY_GIVEN + "_" + realmId, Boolean.TRUE);
    }

    static boolean isRotationKeyGiven(HttpSession session, String realmId) {
        return session != null && session.getAttribute(ROTATION_KEY_GIVEN + "_" + realmId) != null;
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
