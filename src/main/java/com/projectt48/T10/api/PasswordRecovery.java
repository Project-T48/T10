package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RecoveryResult;
import com.projectt48.T10.exceptions.CaptchaRequiredException;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.mail.MailCodeActions;
import com.projectt48.T10.mail.SecurityAlerts;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * A forgotten password, from the address to the new password. What proves the account: one of its rescue
 * keys and, on a realm that sends mail, the code sent to its confirmed address as well — a mailbox alone
 * never opens an account. The rule is held here, whatever the screen: the key alone is enough only where
 * no code can be had — the realm sends no mail, the message could not be sent, or the address was never
 * confirmed — and the log says so.
 *
 * <p>Nothing here says whether an account exists: the answers are the same, a refusal never says which
 * proof was wrong. A key lost is an administrator's affair.
 */
public final class PasswordRecovery {

    private static final String ATTR = "T10_RECOVERY_";
    private static final long LIFETIME_MS = TimeUnit.MINUTES.toMillis(30);

    /** @param guardId the account, or what stands for it — the same for the same unknown address */
    private record Started(String guardId, boolean known, long at) implements Serializable {
    }

    private PasswordRecovery() {
    }

    /** Whether a code is part of it on this realm: what decides whether a screen asks for one. */
    public static boolean usesCode(String realmId) {
        return AppContext.get().getMailService().isAvailable(realmId);
    }

    /**
     * Starts it for this address, and sends the code when there is one to send — in the background.
     *
     * @param clientIp where the request comes from
     * @return false when too many codes were asked for: none was sent, the last one still stands
     * @throws CaptchaRequiredException this realm's captcha has not been passed
     * @throws TooManyAttemptsException too many asked from this address within the minute
     */
    public static boolean start(String realmId, String email, @Nullable String clientIp, HttpSession session) {
        requireCaptcha(realmId);
        IpRateLimiter.assertNotRateLimited("rescue:" + realmId, clientIp, false);
        String address = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        String idUser = Accounts.idUserForRescue(realmId, address).map(UserId::idUser).orElse(null);
        String guardId = idUser != null ? idUser
                : "unknown-" + UUID.nameUUIDFromBytes(address.getBytes(StandardCharsets.UTF_8));
        session.setAttribute(ATTR + realmId, new Started(guardId, idUser != null, System.currentTimeMillis()));
        return !usesCode(realmId)
                || MailCodeActions.startRecovery(session, realmId, guardId, idUser, address, clientIp);
    }

    /**
     * Whether these prove the account, nothing being spent: for a screen that asks for the new password
     * next. {@link #complete} asks again.
     *
     * @param code the code received, null or empty when none came
     * @throws TooManyAttemptsException too many wrong keys: later
     */
    public static boolean check(String realmId, @Nullable String code, String rescueKey, HttpSession session) {
        requireCaptcha(realmId);
        Started started = started(realmId, session);
        return started != null && prove(realmId, started, code, rescueKey, session, false);
    }

    /**
     * Replaces the password: the proofs are checked and spent, the password written, and every connection
     * of the account closed. Its second factor stays, asked at the next login.
     *
     * @throws TooManyAttemptsException too many wrong keys: later
     */
    public static RecoveryResult complete(String realmId, @Nullable String code, String rescueKey, String newPassword,
                                          String confirmPassword, HttpSession session) {
        requireCaptcha(realmId);
        Started started = started(realmId, session);
        if (started == null) {
            return RecoveryResult.NOT_STARTED;
        }
        // Before anything is spent.
        if (newPassword == null || !newPassword.equals(confirmPassword) || !Accounts.isPasswordValid(realmId, newPassword)) {
            return RecoveryResult.PASSWORD_REFUSED;
        }
        // Proved first, spent after: only whoever holds the account hears that the password is its own.
        if (!prove(realmId, started, code, rescueKey, session, false)) {
            return RecoveryResult.PROOF_REFUSED;
        }
        if (AppContext.get().getUserService().isCurrentPassword(realmId, started.guardId(), newPassword)) {
            return RecoveryResult.PASSWORD_UNCHANGED;
        }
        if (!prove(realmId, started, code, rescueKey, session, true)) {
            return RecoveryResult.PROOF_REFUSED;
        }
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(started.guardId());
        update.setPassword(newPassword);
        update.setConfirmPassword(confirmPassword);
        AppContext.get().getUserService().updateConnectAccount(realmId, update, null);
        session.removeAttribute(ATTR + realmId);
        MailCodeActions.endRecovery(session, realmId);
        LogAPI.infoFor("T10", "PasswordRecovery", "[T10] Forgotten password of the account " + started.guardId()
                + " replaced on " + realmId + ".");
        return RecoveryResult.CHANGED;
    }

    private static boolean prove(String realmId, Started started, @Nullable String code, String rescueKey,
                                 HttpSession session, boolean spend) {
        String withoutCode = MailCodeActions.whyWithoutCode(session, realmId, started.guardId());
        boolean codeRight = withoutCode != null
                || MailCodeActions.isRecoveryCode(session, realmId, started.guardId(), code, false);
        // Looked at whatever the code is worth: the time taken says nothing of it. The key is spent only
        // with a right code, and the code after the key, so that a mistake costs neither.
        boolean keyRight = rescueKey != null && !rescueKey.isBlank() && AppContext.get().getKeyService()
                .verifyRescueKey(started.guardId(), realmId, rescueKey.strip(), spend && codeRight);
        boolean proven = codeRight && keyRight && started.known();
        if (proven && spend && withoutCode == null
                && !MailCodeActions.isRecoveryCode(session, realmId, started.guardId(), code, true)) {
            // Spent by another call at the same moment.
            return false;
        }
        if (!proven) {
            LogAPI.infoFor("T10", "PasswordRecovery", "[T10] Forgotten password refused on " + realmId + ": wrong code or key.");
            if (started.known()) {
                SecurityAlerts.loginFailed(realmId, started.guardId());
            }
            return false;
        }
        if (spend && withoutCode != null && usesCode(realmId)) {
            LogAPI.warnFor("T10", "PasswordRecovery", "[T10] The account " + started.guardId() + " of " + realmId
                    + " recovers its password with a rescue key alone: " + withoutCode + ".");
        }
        return true;
    }

    private static @Nullable Started started(String realmId, HttpSession session) {
        return session != null && session.getAttribute(ATTR + realmId) instanceof Started started
                && System.currentTimeMillis() - started.at() <= LIFETIME_MS ? started : null;
    }

    private static void requireCaptcha(String realmId) {
        if (CaptchaGuard.isRequiredForRecovery(realmId)) {
            throw new CaptchaRequiredException(realmId);
        }
    }
}
