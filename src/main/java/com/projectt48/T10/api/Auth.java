package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.RecordUserConnect;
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
        try {
            // Read-only recognition check BEFORE the rate-limit gate: only relaxes the cap, never
            // substitutes for password/OTP verification. A wrong password below must never burn
            // this device's token — only verifyAndRotate() (called on actual success) does that.
            boolean relaxed = false;
            if (deviceToken != null && !deviceToken.isBlank()) {
                Optional<RecordIdUser> maybeIdUser = Accounts.idUserForRescue(realmId, email);
                if (maybeIdUser.isPresent()) {
                    relaxed = AppContext.get().getDeviceTokenService()
                            .isRecognized(maybeIdUser.get().idUser(), realmId, deviceToken);
                }
            }
            IpRateLimiter.assertNotRateLimited("login:" + realmId, clientIp, relaxed);

            Optional<RecordUserConnect> result = AppContext.get().getUserService()
                    .authenticate(realmId, email, rawPassword);

            if (result.isEmpty()) {
                ApiSupport.fireLoginFailure(realmId, email);
                return new AuthResult.InvalidCredentials();
            }

            RecordUserConnect connect = result.get();
            RecordIdUser idUser = new RecordIdUser(connect.idUser());

            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(connect.idUser(), realmId);
            if (block.isPresent()) {
                return new AuthResult.Blocked(block.get().timestampEnd());
            }

            if (ApiSupport.isDisabledBootstrapAdmin(realmId, connect.idUser())) {
                // Permanent by construction: only the host's own code can re-enable it.
                LogAPI.warn("Auth", "[T10] Connexion refusée sur " + realmId
                        + " : le compte admin de bootstrap est désactivé par l'hôte.");
                return new AuthResult.Blocked(-1);
            }

            SecurityContext secContext = ApiSupport.securityContext(realmId, session);

            if (AppContext.get().getUserService().isUseOtp(realmId, connect.idUser())) {
                secContext.setAwaiting2Fa(idUser, session);
                return new AuthResult.AwaitingOtp(connect.idUser());
            }

            secContext.login(idUser, session);
            String newDeviceToken = AppContext.get().getDeviceTokenService()
                    .verifyAndRotate(connect.idUser(), realmId, deviceToken);
            AuthResult.Success success = new AuthResult.Success(connect.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, connect.idUser()));
            return success;

        } catch (RealmLoginDisabledException e) {
            return new AuthResult.LoginDisabled();
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, email, e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }


    /**
     * Validates the OTP code for an authentication left pending by login() (AwaitingOtp). Must
     * be called with the same HttpSession as login(), which carries the "awaiting 2FA" state.
     * Returns InvalidCredentials if no authentication is pending on this realm for this session.
     */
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

            String secret = AppContext.get().getUserService().verify2FaCode(realmId, pending.idUser(), code);
            if (secret == null) {
                ApiSupport.fireLoginFailure(realmId, pending.idUser());
                return new AuthResult.InvalidCredentials();
            }

            // Re-checked here (not just in login()): an admin could block the user in the window
            // between login() and this call, mid-2FA — same defensive-recheck discipline as the
            // IpRateLimiter check above.
            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(pending.idUser(), realmId);
            if (block.isPresent()) {
                return new AuthResult.Blocked(block.get().timestampEnd());
            }

            if (ApiSupport.isDisabledBootstrapAdmin(realmId, pending.idUser())) {
                return new AuthResult.Blocked(-1);
            }

            secContext.login(pending, session);
            String newDeviceToken = AppContext.get().getDeviceTokenService()
                    .verifyAndRotate(pending.idUser(), realmId, deviceToken);
            AuthResult.Success success = new AuthResult.Success(pending.idUser(), newDeviceToken);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, pending.idUser()));
            return success;

        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, pending.idUser(), e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
    }


    /**
     * Logs the session out for this specific realm only — other authenticated realms on the
     * same session are unaffected (see logout() in SecurityContext).
     */
    public static void logout(String realmId, HttpSession session) {
        ApiSupport.securityContext(realmId, session).logout(session);
    }


    /**
     * Whether the session is authenticated on this specific realm (not other realms — see
     * getAuthenticatedRealms() for the global view).
     */
    public static boolean isAuthenticated(String realmId, HttpSession session) {
        return ApiSupport.securityContext(realmId, session).isAuthenticated();
    }


    /**
     * Lists the realmIds this session is currently authenticated on.
     */
    public static List<String> getAuthenticatedRealms(HttpSession session) {
        return SecurityContext.getListRealm(session, true).stream()
                .map(AppConfig::getRealmId)
                .toList();
    }


    /**
     * Logs the session out of every realm it's currently authenticated on — the "all realms"
     * counterpart to logout(realmId, session)/getAuthenticatedRealms(session).
     */
    public static void logoutAll(HttpSession session) {
        SecurityContext.logoutAll(session);
    }


    /**
     * Whether this session was just sent back to login because it timed out — for a login screen
     * that wants to say why rather than reappearing with no explanation.
     * <p>
     * <b>One-shot:</b> reading it clears it, so the message shows once and does not survive a
     * refresh of the login page.
     */
    public static boolean consumeSessionExpired(String realmId, HttpSession session) {
        return TargetUrlCache.consumeSessionExpiredFlag(session, realmId);
    }


    /**
     * Whether this session was just cut because an administrator blocked the account — distinct
     * from {@link #consumeSessionExpired} on purpose: "your session ended" and "your account was
     * blocked" are not the same message, and telling someone the wrong one wastes their time.
     * <p>
     * Same one-shot semantics.
     */
    public static boolean consumeAccountBlocked(String realmId, HttpSession session) {
        return TargetUrlCache.consumeAccountBlockedFlag(session, realmId);
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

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
}
