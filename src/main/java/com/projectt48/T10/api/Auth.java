package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AccountAwaitingValidationException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Auth {
    private Auth() {
    }

    public static AuthResult login(String realmId, String email, String rawPassword, String clientIp, String deviceToken, HttpSession session) {
        return authenticate(realmId, email, rawPassword, clientIp, deviceToken, session, true);
    }

    /**
     * Credentials presented with a single request (HTTP Basic), checked exactly as {@link #login}
     * checks them — kill switch, captcha, rate limit, block, password — without leaving anything
     * half-open.
     *
     * @param sessionToOpen the session a successful login opens, or null to authenticate the
     * request alone.
     * @return as login(), except that an account owing a second factor gets AwaitingOtp with
     * nothing recorded anywhere
     */
    public static AuthResult authenticateRequest(String realmId, String email, String rawPassword, String clientIp,
                                                 HttpSession sessionToOpen) {
        return authenticate(realmId, email, rawPassword, clientIp, null, sessionToOpen, false);
    }

    /**
     * @param interactive whether the caller can go on to a second-factor step: only then is the
     * session marked as awaiting the code
     */
    private static AuthResult authenticate(String realmId, String email, String rawPassword, String clientIp,
                                           String deviceToken, HttpSession session, boolean interactive) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "login");
        }
        // Before the credentials are looked at, so a robot learns nothing about them
        // (CaptchaGuard).
        if (CaptchaGuard.isRequired(realmId, session)) {
            return new AuthResult.CaptchaRequired();
        }
        try {
            Optional<UserId> account = Accounts.idUserForRescue(realmId, email);

            // The device this token was given to, matched once and rotated by its id below.
            Optional<Long> device = Optional.empty();
            if (deviceToken != null && !deviceToken.isBlank()) {
                if (account.isPresent()) {
                    device = AppContext.get().getDeviceTokenService()
                            .recognize(account.get().idUser(), realmId, deviceToken);
                } else {
                   PasswordHasher.verifyDummy(deviceToken);
                }
            }
            IpRateLimiter.assertNotRateLimited("login:" + realmId, clientIp, device.isPresent());

            if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
                // Said before anything about the account, as the password check would have said it.
                return new AuthResult.LoginDisabled();
            }

            if (account.isPresent()) {
                Optional<AuthResult.Blocked> blocked = blockedResult(realmId, account.get().idUser());
                if (blocked.isPresent()) {
                    PasswordHasher.verifyDummy(rawPassword != null ? rawPassword : "");
                    return blocked.get();
                }
            }

            Optional<UserCredentials> result = AppContext.get().getUserService()
                    .authenticate(realmId, email, rawPassword);

            if (result.isEmpty()) {
                ApiSupport.fireLoginFailure(realmId, email);
                return new AuthResult.InvalidCredentials();
            }

            UserCredentials connect = result.get();
            UserId idUser = new UserId(connect.idUser());

            // Once more: a block set while the password was being checked.
            Optional<AuthResult.Blocked> blockedMeanwhile = blockedResult(realmId, connect.idUser());
            if (blockedMeanwhile.isPresent()) {
                return blockedMeanwhile.get();
            }

            if (AppContext.get().getUserService().isUseOtp(realmId, connect.idUser())) {
                if (interactive) {
                    ApiSupport.securityContext(realmId, session).setAwaiting2Fa(idUser, session);
                }
                return new AuthResult.AwaitingOtp(connect.idUser());
            }

            if (session == null) {
                // One request authenticated, no session opened: nothing to announce as a login.
                return new AuthResult.Success(connect.idUser(), null);
            }
            ApiSupport.securityContext(realmId, session).login(idUser, session);
            String newDeviceToken = issueDeviceToken(connect.idUser(), realmId, deviceToken,
                    account.isPresent() && account.get().idUser().equals(connect.idUser()) ? device : Optional.empty());
            AuthResult.Success success = new AuthResult.Success(connect.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, connect.idUser());
            notePendingAccountRequests(realmId, connect.idUser(), session);
            return success;

        } catch (RealmLoginDisabledException e) {
            return new AuthResult.LoginDisabled();
        } catch (AccountAwaitingValidationException e) {
            return new AuthResult.AwaitingValidation();
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, email, e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }

    /**
     * Opens the session of an account that has just been created, in the same breath as its
     * creation — without asking again for what was just given.
     *
     * @param idUser the identity the registration produced
     * @return whether the session was opened
     */
    static boolean openSessionAfterRegistration(String realmId, String idUser, HttpSession session) {
        if (idUser == null || session == null) {
            return false;
        }
        if (KillSwitch.isEngaged()) {
            LogAPI.config("Auth", "[T10] Session refused after registration on " + realmId
                    + ": installation shut down by its operator.");
            return false;
        }
        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            LogAPI.config("Auth", "[T10] Session refused after registration on " + realmId
                    + ": this realm does not allow login.");
            return false;
        }
        if (blockedResult(realmId, idUser).isPresent()) {
            LogAPI.warn("Auth", "[T10] Session refused after registration on " + realmId
                    + " for identity " + idUser + ": account blocked.");
            return false;
        }
        ApiSupport.securityContext(realmId, session).login(new UserId(idUser), session);
        ApiSupport.fireLoginSuccess(realmId, idUser);
        notePendingAccountRequests(realmId, idUser, session);
        LogAPI.config("Auth", "[T10] Session opened following the registration on " + realmId
                + " for identity " + idUser + ".");
        return true;
    }

    static boolean openSessionAfterRegistration(String realmId, String idUser, VaadinSession session) {
        return openSessionAfterRegistration(realmId, idUser, VaadinSessionBridge.toHttpSession(session));
    }

    public static AuthResult verifyOtp(String realmId, String code, String clientIp, String deviceToken, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "verifyOtp");
        }
        SecurityContext secContext = ApiSupport.securityContext(realmId, session);

        if (secContext.getStatus() != SecurityContext.AuthStatus.AWAITING_2FA || secContext.getUser() == null) {
            return new AuthResult.InvalidCredentials();
        }

        UserId pending = secContext.getUser();
        try {
            Optional<Long> device = AppContext.get().getDeviceTokenService()
                    .recognize(pending.idUser(), realmId, deviceToken);
            IpRateLimiter.assertNotRateLimited("otp:" + realmId, clientIp, device.isPresent());

            Optional<AuthResult.Blocked> blocked = blockedResult(realmId, pending.idUser());
            if (blocked.isPresent()) {
                return blocked.get();
            }

            String secret = AppContext.get().getUserService().verify2FaCode(realmId, pending.idUser(), code);
            if (secret == null) {
                ApiSupport.fireLoginFailure(realmId, pending.idUser());
                return new AuthResult.InvalidCredentials();
            }

            secContext.login(pending, session);
            String newDeviceToken = issueDeviceToken(pending.idUser(), realmId, deviceToken, device);
            AuthResult.Success success = new AuthResult.Success(pending.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, pending.idUser());
            notePendingAccountRequests(realmId, pending.idUser(), session);
            return success;

        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, pending.idUser(), e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }

    private static Optional<AuthResult.Blocked> blockedResult(String realmId, String idUser) {
        Optional<AccountBlock> block = AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId);
        if (block.isPresent()) {
            return Optional.of(new AuthResult.Blocked(block.get().timestampEnd()));
        }
        if (ApiSupport.isDisabledBootstrapAdmin(realmId, idUser)) {
            // Permanent by construction: only the host's own code can re-enable it.
            LogAPI.warn("Auth", "[T10] Login refused on " + realmId
                    + ": the bootstrap admin account is disabled by the host.");
            return Optional.of(new AuthResult.Blocked(-1));
        }
        return Optional.empty();
    }

    /**
     * Counts the registrations waiting on this account's address, once, at the login that opened
     * the session — so the first T10 page says so (see
     * Accounts#consumePendingAccountRequestsNotice).
     */
    static void notePendingAccountRequests(String realmId, String idUser, HttpSession session) {
        try {
            String email = AppContext.get().getUserService().email(idUser);
            // Waiting for this person: a request they already agreed to waits for the realm, not
            // them.
            int waiting = AppContext.get().getAccountVerifiedService().getAwaitingUserForEmail(email).size();
            TargetUrlCache.markPendingAccountRequests(session, waiting);
        } catch (RuntimeException failure) {
            LogAPI.config("Auth", "[T10] Account creation requests not counted for the session on "
                    + realmId + ": " + failure.getMessage());
        }
        noteWaitingOrders(realmId, idUser, session);
    }

    /**
     * Marks in the session which orders this account may collect — the ones that were already
     * waiting when it signed in.
     */
    private static void noteWaitingOrders(String realmId, String idUser, HttpSession session) {
        try {
            List<PendingOrderType> ready = AppContext.get().getPendingOrderService()
                    .waitingFor(realmId, idUser).stream()
                    .map(PendingOrder::type)
                    .toList();
            ApiSupport.markOrdersReady(session, realmId, ready);
            ApiSupport.markOrdersToOffer(session, realmId, !ready.isEmpty());
            // Keys noted at a former connection are not kept: a new connection prepares its own.
            ApiSupport.keepKeysToNote(session, realmId, List.of());
        } catch (RuntimeException failure) {
            // A login that otherwise succeeded must not fail over this: the order stays in the
            // table and the next connection offers it again.
            LogAPI.config("Auth", "[T10] Pending orders not collected for the session on "
                    + realmId + ": " + failure.getMessage());
        }
        try {
            Arrival.noteAtLogin(realmId, idUser, session);
        } catch (RuntimeException failure) {
            // The steps stay enforced on the realm's own pages (AccountSecurityFilter).
            LogAPI.config("Auth", "[T10] Arrival not decided for the session on " + realmId + ": "
                    + failure.getMessage());
        }
    }

    /** A new token for the device — the one {@code device} recognised forgotten. None asked: none given. */
    private static String issueDeviceToken(String idUser, String realmId, String presentedToken, Optional<Long> device) {
        if (presentedToken == null) {
            return null;
        }
        return AppContext.get().getDeviceTokenService().rotate(idUser, realmId, device);
    }

    public static void logout(String realmId, HttpSession session) {
        ApiSupport.securityContext(realmId, session).logout(session);
    }

    public static boolean isAuthenticated(String realmId, HttpSession session) {
        return ApiSupport.securityContext(realmId, session).isAuthenticated();
    }

    public static List<String> getAuthenticatedRealms(HttpSession session) {
        return SecurityContext.getListRealm(session, true).stream()
                .map(AppConfig::getRealmId)
                .toList();
    }

    public static void logoutAll(HttpSession session) {
        SecurityContext.logoutAll(session);
    }

    public static boolean consumeSessionExpired(String realmId, HttpSession session) {
        return TargetUrlCache.consumeSessionExpiredFlag(session, realmId);
    }

    public static boolean consumeAccountBlocked(String realmId, HttpSession session) {
        return TargetUrlCache.consumeAccountBlockedFlag(session, realmId);
    }

    /**
     * Why this realm's connection was closed from elsewhere — the translation key of the message —
     * once; empty when it was not (see Connections, ConnectionCutService).
     */
    public static java.util.Optional<String> consumeConnectionClosed(String realmId, HttpSession session) {
        return java.util.Optional.ofNullable(TargetUrlCache.consumeConnectionClosed(session, realmId));
    }

    /**
     * How many registrations are waiting on the address of the account that just logged in, once —
     * zero afterwards, and zero when there is nothing waiting.
     */
    public static int consumePendingAccountRequestsNotice(HttpSession session) {
        return TargetUrlCache.consumePendingAccountRequests(session);
    }

    public static AuthResult login(String realmId, String email, String rawPassword, String clientIp, String deviceToken, VaadinSession session) {
        return login(realmId, email, rawPassword, clientIp, deviceToken, VaadinSessionBridge.toHttpSession(session));
    }

    public static AuthResult verifyOtp(String realmId, String code, String clientIp, String deviceToken, VaadinSession session) {
        return verifyOtp(realmId, code, clientIp, deviceToken, VaadinSessionBridge.toHttpSession(session));
    }

    public static void logout(String realmId, VaadinSession session) {
        logout(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean isAuthenticated(String realmId, VaadinSession session) {
        return isAuthenticated(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static List<String> getAuthenticatedRealms(VaadinSession session) {
        return getAuthenticatedRealms(VaadinSessionBridge.toHttpSession(session));
    }

    public static void logoutAll(VaadinSession session) {
        logoutAll(VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean consumeSessionExpired(String realmId, VaadinSession session) {
        return consumeSessionExpired(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean consumeAccountBlocked(String realmId, VaadinSession session) {
        return consumeAccountBlocked(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #consumeConnectionClosed(String, HttpSession)}. */
    public static java.util.Optional<String> consumeConnectionClosed(String realmId, VaadinSession session) {
        return consumeConnectionClosed(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #consumePendingAccountRequestsNotice(HttpSession)}. */
    public static int consumePendingAccountRequestsNotice(VaadinSession session) {
        return consumePendingAccountRequestsNotice(VaadinSessionBridge.toHttpSession(session));
    }
}
