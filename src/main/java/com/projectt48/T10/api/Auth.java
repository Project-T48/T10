package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.T10.records.RecordUserConnect;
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
        // groupe statique, non instanciable
    }


    public static AuthResult login(String realmId, String email, String rawPassword, String clientIp, String deviceToken, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "login");
        }
        // Before the credentials are looked at, so a robot learns nothing about them (CaptchaGuard).
        if (CaptchaGuard.isRequired(realmId, session)) {
            return new AuthResult.CaptchaRequired();
        }
        try {
            Optional<RecordIdUser> account = Accounts.idUserForRescue(realmId, email);


            boolean relaxed = false;
            if (deviceToken != null && !deviceToken.isBlank()) {
                if (account.isPresent()) {
                    relaxed = AppContext.get().getDeviceTokenService()
                            .isRecognized(account.get().idUser(), realmId, deviceToken);
                } else {
                   PasswordHasher.verifyDummy(deviceToken);
                }
            }
            IpRateLimiter.assertNotRateLimited("login:" + realmId, clientIp, relaxed);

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

            Optional<RecordUserConnect> result = AppContext.get().getUserService()
                    .authenticate(realmId, email, rawPassword);

            if (result.isEmpty()) {
                ApiSupport.fireLoginFailure(realmId, email);
                return new AuthResult.InvalidCredentials();
            }

            RecordUserConnect connect = result.get();
            RecordIdUser idUser = new RecordIdUser(connect.idUser());

            // Once more: a block set while the password was being checked.
            Optional<AuthResult.Blocked> blockedMeanwhile = blockedResult(realmId, connect.idUser());
            if (blockedMeanwhile.isPresent()) {
                return blockedMeanwhile.get();
            }

            SecurityContext secContext = ApiSupport.securityContext(realmId, session);

            if (AppContext.get().getUserService().isUseOtp(realmId, connect.idUser())) {
                secContext.setAwaiting2Fa(idUser, session);
                return new AuthResult.AwaitingOtp(connect.idUser());
            }

            secContext.login(idUser, session);
            String newDeviceToken = issueDeviceToken(connect.idUser(), realmId, deviceToken);
            AuthResult.Success success = new AuthResult.Success(connect.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, connect.idUser()));
            notePendingAccountRequests(realmId, connect.idUser(), session);
            return success;

        } catch (RealmLoginDisabledException e) {
            return new AuthResult.LoginDisabled();
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, email, e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }

    /**
     * Opens the session of an account that has just been created, in the same breath as its
     * creation — without asking again for what was just given.
     * <p>
     * <b>Nothing is taken on trust here.</b> The visitor chose the password a moment ago in this
     * same session, and when the realm's registration asked for a second factor they set up the
     * authenticator and typed a valid code: that code is what created the account. Both factors
     * have been proved, more recently and more directly than any sign-in would prove them. Asking
     * for them again is friction with no evidence behind it.
     * <p>
     * It goes through {@link SecurityContext#login}, the one funnel every way in ends at — so the
     * session id is renewed against fixation, the identity is shared with the session's other
     * realms, and the host's realm-opened listener runs, exactly as for a password login.
     * <p>
     * And it is what makes an interrupted registration recoverable: with a session open, the
     * summary and the realm's own steps are one road, walked now or on coming back.
     *
     * <b>What is proved is not what is permitted.</b> Having just created the account says who this
     * is; it does not say the account may open a session. Everything a password login refuses for
     * reasons other than the credentials is refused here too, and for the same reasons: the service
     * switched off by its operator, a realm that takes registrations but allows no login, an
     * identity blocked elsewhere. The account is created either way — it simply does not open.
     *
     * @param idUser the identity the registration produced — never an account created for somebody
     *               else, which is why this is not public API
     * @return whether the session was opened
     */
    static boolean openSessionAfterRegistration(String realmId, String idUser, HttpSession session) {
        if (idUser == null || session == null) {
            return false;
        }
        if (KillSwitch.isEngaged()) {
            LogAPI.config("Auth", "[T10] Session refusée après inscription sur " + realmId
                    + " : installation coupée par son exploitant.");
            return false;
        }
        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            LogAPI.config("Auth", "[T10] Session refusée après inscription sur " + realmId
                    + " : ce realm n'autorise pas la connexion.");
            return false;
        }
        if (blockedResult(realmId, idUser).isPresent()) {
            LogAPI.warn("Auth", "[T10] Session refusée après inscription sur " + realmId
                    + " pour l'identité " + idUser + " : compte bloqué.");
            return false;
        }
        ApiSupport.securityContext(realmId, session).login(new RecordIdUser(idUser), session);
        ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
        notePendingAccountRequests(realmId, idUser, session);
        LogAPI.config("Auth", "[T10] Session ouverte à la suite de l'inscription sur " + realmId
                + " pour l'identité " + idUser + ".");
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

        RecordIdUser pending = secContext.getUser();
        try {
            boolean relaxed = deviceToken != null && !deviceToken.isBlank()
                    && AppContext.get().getDeviceTokenService().isRecognized(pending.idUser(), realmId, deviceToken);
            IpRateLimiter.assertNotRateLimited("otp:" + realmId, clientIp, relaxed);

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
            String newDeviceToken = issueDeviceToken(pending.idUser(), realmId, deviceToken);
            AuthResult.Success success = new AuthResult.Success(pending.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, pending.idUser()));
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
            LogAPI.warn("Auth", "[T10] Connexion refusée sur " + realmId
                    + " : le compte admin de bootstrap est désactivé par l'hôte.");
            return Optional.of(new AuthResult.Blocked(-1));
        }
        return Optional.empty();
    }


    /**
     * Counts the registrations waiting on this account's address, once, at the login that opened the
     * session — so the first T10 page says so (see Accounts#consumePendingAccountRequestsNotice).
     * <p>
     * Here rather than on every page render: this is one indexed read per login, and the answer is
     * about the identity, not about the page being opened. A failure to count must never fail a
     * login that has otherwise succeeded, so a database in trouble simply says nothing.
     */
    static void notePendingAccountRequests(String realmId, String idUser, HttpSession session) {
        try {
            String email = AppContext.get().getUserService().email(idUser);
            int waiting = AppContext.get().getUserVerifiedService().getPendingForEmail(email).size();
            TargetUrlCache.markPendingAccountRequests(session, waiting);
        } catch (RuntimeException failure) {
            LogAPI.config("Auth", "[T10] Demandes de création de compte non comptées pour la session sur "
                    + realmId + " : " + failure.getMessage());
        }
        noteWaitingOrders(realmId, idUser, session);
    }

    /**
     * Marks in the session which orders this account may collect — the ones that were already
     * waiting when it signed in.
     * <p>
     * <b>Read here and nowhere else, and that is the whole mechanism.</b> An order says "at your
     * next connection", so what makes it collectable is the login, not the fact of being connected.
     * A screen asking the database directly would carry out an order placed a minute ago in this
     * same session, and the reconnection — the proof the order is paid with — would never have
     * happened.
     * <p>
     * Only the kinds are kept. Nothing is carried out here: the keys are minted by the screen that
     * shows them, so nothing secret passes through the session (see Service.PendingOrders).
     */
    private static void noteWaitingOrders(String realmId, String idUser, HttpSession session) {
        try {
            List<PendingOrderType> ready = AppContext.get().getPendingOrders()
                    .waitingFor(realmId, idUser).stream()
                    .map(PendingOrder::type)
                    .toList();
            ApiSupport.markOrdersReady(session, realmId, ready);
        } catch (RuntimeException failure) {
            // A login that otherwise succeeded must not fail over this: the order stays in the
            // table and the next connection offers it again.
            LogAPI.config("Auth", "[T10] Ordres en attente non relevés pour la session sur "
                    + realmId + " : " + failure.getMessage());
        }
    }

    private static String issueDeviceToken(String idUser, String realmId, String presentedToken) {
        if (presentedToken == null) {
            return null;
        }
        return AppContext.get().getDeviceTokenService().verifyAndRotate(idUser, realmId, presentedToken);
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
     * How many registrations are waiting on the address of the account that just logged in, once —
     * zero afterwards, and zero when there is nothing waiting.
     * <p>
     * Counted at the login (one read), shown by whichever page reads this first: T10 shows it on its
     * own pages, and a host that would rather say it on its landing page reads it here instead.
     * Not a screen of its own and not a popup: a session logged into ten realms would mean ten
     * interruptions, and an interruption that repeats is one people learn to click away.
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

    /** VaadinSession overload of {@link #consumePendingAccountRequestsNotice(HttpSession)}. */
    public static int consumePendingAccountRequestsNotice(VaadinSession session) {
        return consumePendingAccountRequestsNotice(VaadinSessionBridge.toHttpSession(session));
    }
}
