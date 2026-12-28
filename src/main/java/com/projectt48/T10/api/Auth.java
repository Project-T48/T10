package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.exceptions.AccountAwaitingValidationException;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.RealmLoginDisabledException;
import com.projectt48.T10.enums.PendingOrderType;
import jakarta.annotation.Nullable;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.mail.AddressRule;
import com.projectt48.T10.mail.KnownDevices;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

// =====================================================================
public final class Auth {
    private Auth() {
    }

    public static AuthResult login(String realmId, String email, String rawPassword, String clientIp, String deviceToken, HttpSession session) {
        AuthResult result = authenticate(realmId, email, rawPassword, clientIp, deviceToken, () -> session, true);
        return ApiSupport.logRefusal(realmId, "password", result, whoseAddress(realmId, email, result), session);
    }

    /**
     * Credentials presented with a single request (HTTP Basic), checked exactly as {@link #login}
     * checks them — kill switch, captcha, rate limit, password, block — without leaving anything
     * half-open.
     *
     * @param sessionToOpen gives the session a successful login opens — asked only once the
     * password is accepted, so a refused attempt leaves no session behind; null, or giving null,
     * to authenticate the request alone.
     * @return as login(), except that an account owing a second factor gets AwaitingOtp with
     * nothing recorded anywhere
     */
    public static AuthResult authenticateRequest(String realmId, String email, String rawPassword, String clientIp,
                                                 Supplier<HttpSession> sessionToOpen) {
        AuthResult result = authenticate(realmId, email, rawPassword, clientIp, null,
                sessionToOpen != null ? sessionToOpen : () -> null, false);
        return ApiSupport.logRefusal(realmId, "password", result, whoseAddress(realmId, email, result), null);
    }

    /**
     * Whose address a refused password login named — looked up for the log only, once refused;
     * never the address itself.
     */
    private static String whoseAddress(String realmId, String email, AuthResult result) {
        if (result instanceof AuthResult.Success || result instanceof AuthResult.ArrivalRequired
                || result instanceof AuthResult.AwaitingOtp || email == null || email.isBlank()) {
            return null;
        }
        try {
            return Accounts.idUserForRescue(realmId, email).map(id -> "identity " + id.idUser())
                    .orElse("unknown address");
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param session asked for only when something is recorded in it: at once when interactive,
     * otherwise once the login is accepted
     * @param interactive whether the caller can go on to a second-factor step: only then is the
     * session marked as awaiting the code
     */
    private static AuthResult authenticate(String realmId, String email, String rawPassword, String clientIp,
                                           String deviceToken, Supplier<HttpSession> session, boolean interactive) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "login");
        }
        // Before the credentials are looked at, so a robot learns nothing about them
        // (CaptchaGuard).
        if (CaptchaGuard.isRequired(realmId, interactive ? session.get() : null)) {
            return new AuthResult.CaptchaRequired();
        }
        Optional<UserId> account = Accounts.idUserForRescue(realmId, email);
        try {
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

            Optional<UserCredentials> result = AppContext.get().getUserService()
                    .authenticate(realmId, email, rawPassword);

            if (result.isEmpty()) {
                ApiSupport.fireLoginFailure(realmId,
                        LoginAttempt.password(account.map(UserId::idUser).orElse(null), email));
                return new AuthResult.InvalidCredentials();
            }

            UserCredentials connect = result.get();
            UserId idUser = new UserId(connect.idUser());

            // Only once the password is right: a wrong one learns nothing about the account, not
            // even that it is blocked.
            Optional<AuthResult.Blocked> blocked = blockedResult(realmId, connect.idUser());
            if (blocked.isPresent()) {
                return blocked.get();
            }

            // Here and nowhere else: only a login by password asks about the password.
            boolean passwordExpired = AppContext.get().getUserService().isPasswordExpired(realmId, connect.idUser());

            if (AppContext.get().getUserService().isUseOtp(realmId, connect.idUser())) {
                if (interactive) {
                    HttpSession awaiting = session.get();
                    ApiSupport.securityContext(realmId, awaiting).setAwaiting2Fa(idUser, awaiting);
                    ApiSupport.markPasswordExpired(awaiting, realmId, passwordExpired);
                }
                return new AuthResult.AwaitingOtp(connect.idUser());
            }

            if (!interactive) {
                // A single request has nowhere to go through what is owed — a password to choose,
                // keys to note, a step to answer: no session comes of it, and the caller is refused
                // (ServletSecurityFilter).
                Optional<HandOffStep> owed = passwordExpired ? Optional.of(HandOffStep.PASSWORD_ROTATION)
                        : Arrival.owedWithoutSession(realmId, connect.idUser());
                if (owed.isPresent()) {
                    return new AuthResult.ArrivalRequired(connect.idUser(), owed.get(), null);
                }
                HttpSession opened = session.get();
                if (opened == null) {
                    // One request authenticated, no session opened: nothing to announce as a login.
                    return new AuthResult.Success(connect.idUser(), null);
                }
                return openRealm(realmId, connect.idUser(), false, null, opened);
            }
            String newDeviceToken = issueDeviceToken(connect.idUser(), realmId, deviceToken,
                    account.isPresent() && account.get().idUser().equals(connect.idUser()) ? device : Optional.empty());
            return openRealm(realmId, connect.idUser(), passwordExpired, newDeviceToken, session.get());

        } catch (RealmLoginDisabledException e) {
            return new AuthResult.LoginDisabled();
        } catch (AccountAwaitingValidationException e) {
            return new AuthResult.AwaitingValidation();
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId,
                    LoginAttempt.password(account.map(UserId::idUser).orElse(null), email), e.getRetryAfterSeconds());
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
        AuthResult opened = openRealm(realmId, idUser, false, null, session);
        LogAPI.config("Auth", "[T10] Session opened following the registration on " + realmId
                + " for identity " + idUser + (opened instanceof AuthResult.ArrivalRequired
                ? ", held at its arrival." : "."));
        return true;
    }

    public static AuthResult verifyOtp(String realmId, String code, String clientIp, String deviceToken, HttpSession session) {
        UserId awaiting = session == null ? null : ApiSupport.securityContext(realmId, session).getUser();
        AuthResult result = checkOtp(realmId, code, clientIp, deviceToken, session);
        return ApiSupport.logRefusal(realmId, "second factor", result,
                awaiting != null ? "identity " + awaiting.idUser() : null, session);
    }

    private static AuthResult checkOtp(String realmId, String code, String clientIp, String deviceToken, HttpSession session) {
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
                ApiSupport.fireLoginFailure(realmId, LoginAttempt.otp(pending.idUser()));
                return new AuthResult.InvalidCredentials();
            }

            String newDeviceToken = issueDeviceToken(pending.idUser(), realmId, deviceToken, device);
            // The password's own verdict, marked when it was accepted.
            // Here and nowhere else: only a login by code asks about what gave it.
            boolean secondFactorDue = AppContext.get().getSecondFactorRenewalService()
                    .isDue(realmId, pending.idUser(), secret);
            return openRealm(realmId, pending.idUser(), ApiSupport.isPasswordExpired(session, realmId),
                    secondFactorDue, newDeviceToken, session);

        } catch (TooManyAttemptsException e) {
            // A renewal waiting for this code: its lineage, spent already, renews nothing any more.
            SessionRenewals.secondFactorRefused(realmId, session);
            ApiSupport.fireAccountLocked(realmId, LoginAttempt.otp(pending.idUser()), e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }

    /**
     * Opens the realm to an account whose proof was accepted — the one way every login ends:
     * password, second factor, identity provider, passkey, registration. What it finds waiting is
     * marked first; then the realm is opened usable ({@link AuthResult.Success}), or held at its
     * arrival when anything is owed ({@link AuthResult.ArrivalRequired}) — never usable with
     * something owed, whoever reads the result.
     *
     * @param passwordExpired whether the password this login was proved with has to go
     */
    static AuthResult openRealm(String realmId, String idUser, boolean passwordExpired, String deviceToken,
                                HttpSession session) {
        return openRealm(realmId, idUser, passwordExpired, false, deviceToken, session);
    }

    private static AuthResult openRealm(String realmId, String idUser, boolean passwordExpired,
                                        boolean secondFactorDue, String deviceToken, HttpSession session) {
        ApiSupport.markPasswordExpired(session, realmId, passwordExpired);
        ApiSupport.markSecondFactorDue(session, realmId, secondFactorDue);
        notePendingAccountRequests(realmId, idUser, session);
        AddressConfirmation.markOwed(realmId, session, addressOwed(realmId, idUser));
        boolean owed = Arrival.owedAtLogin(realmId, idUser, session);
        ApiSupport.securityContext(realmId, session).login(new UserId(idUser), session, owed);
        KnownDevices.loggedIn(realmId, idUser, session);
        ApiSupport.fireLoginSuccess(realmId, idUser);
        if (!owed) {
            return new AuthResult.Success(idUser, deviceToken);
        }
        HandOffStep step = Arrival.firstOwed(realmId, session);
        LogAPI.info("Auth", "[T10] Login of identity " + idUser + " on " + realmId
                + " held at its arrival: " + step + " owed first.");
        return new AuthResult.ArrivalRequired(idUser, step, deviceToken);
    }

    /** Not known is not owed: only a rule that can be read holds anybody. */
    private static boolean addressOwed(String realmId, String idUser) {
        try {
            return AddressRule.holds(realmId, idUser);
        } catch (RuntimeException failure) {
            LogAPI.warn("Auth", "[T10] Whether the address of " + idUser + " is confirmed on " + realmId
                    + " could not be read: " + failure.getMessage());
            return false;
        }
    }

    static Optional<AuthResult.Blocked> blockedResult(String realmId, String idUser) {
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

    /**
     * Whether this session may use this realm: signed in, second factor given, nothing owed. A session
     * held at its arrival (a password to replace, keys to note, a step to answer) is not — it is told
     * apart by {@link Arrival#isDue}.
     */
    public static boolean isAuthenticated(String realmId, HttpSession session) {
        return ApiSupport.securityContext(realmId, session).isAuthenticated();
    }

    /**
     * Whether this session holds a finished connection to this realm, with this permission there —
     * what a part of a page of another realm asks before showing anything: signed in, a second
     * factor awaited does not count, with nothing still owed to the realm.
     *
     * @param permission null for any account
     */
    public static boolean holdsConnection(String realmId, @Nullable String permission, HttpSession session) {
        if (session == null || !Realms.isRealmRegistered(realmId) || !isAuthenticated(realmId, session)
                || Arrival.isDue(realmId, session)) {
            return false;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return idUser != null && Accounts.isRegistrationUsable(realmId, idUser)
                && (permission == null || Permissions.has(realmId, idUser, permission));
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
}
