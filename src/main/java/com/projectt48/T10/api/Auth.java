package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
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
            return success;

        } catch (RealmLoginDisabledException e) {
            return new AuthResult.LoginDisabled();
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, email, e.getRetryAfterSeconds());
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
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
