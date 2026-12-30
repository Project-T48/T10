package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailCodeState;
import com.projectt48.T10.exceptions.CaptchaRequiredException;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.mail.AddressRule;
import com.projectt48.T10.mail.MailCodeActions;
import com.projectt48.T10.mail.MailCodes;
import com.projectt48.T10.mail.MailService;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Locale;

/**
 * Proves that an address is its account's: a code sent there, typed back in the same session. Only on a
 * realm that sends mail; elsewhere nothing here is available, and nothing is asked of anybody. A
 * confirmation counts for one realm, and for the address it was made with.
 */
public final class AddressConfirmation {

    /** Session attribute, per realm: this login is held until its address is confirmed. */
    private static final String ATTR_OWED = "T10_ADDRESS_OWED_";
    /** Session attribute, per realm: the address a registration proved. */
    private static final String ATTR_PROVEN = "T10_ADDRESS_PROVEN_";

    private AddressConfirmation() {
    }

    // ===== An account =====

    /** Whether an account of this realm may confirm its address: the realm sends mail, to an address mail reaches. */
    public static boolean isAvailable(String realmId, HttpSession session) {
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return idUser != null && mail().isAvailable(realmId)
                && MailAddress.isReachable(AppContext.get().getUserService().email(idUser));
    }

    /** The address of the account this session holds: the one a code is sent to. */
    public static String address(String realmId, HttpSession session) {
        return AppContext.get().getUserService()
                .email(ApiSupport.requireArrivingAccount(realmId, session, "Reading an address"));
    }

    public static boolean isConfirmed(String realmId, String idUser) {
        return AddressRule.isConfirmed(realmId, idUser);
    }

    /**
     * Sends a code to the address of the account this session holds, and waits for the server's answer.
     * It cancels the one before.
     *
     * @param clientIp where the request comes from, for the number of codes one address may ask for
     * @throws IllegalArgumentException the session is not signed in to this realm
     */
    public static MailCodeState request(String realmId, @Nullable String clientIp, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Confirming an address");
        if (AddressRule.isConfirmed(realmId, idUser)) {
            return MailCodeState.NOT_NEEDED;
        }
        String address = AppContext.get().getUserService().email(idUser);
        if (KillSwitch.isEngaged() || !MailAddress.isReachable(address)) {
            return MailCodeState.NOT_AVAILABLE;
        }
        return MailCodeActions.send(session, realmId, MailCodes.Purpose.CONFIRM_ADDRESS, subject(idUser, address),
                address, AppContext.get().getUserService().username(realmId, idUser),
                I18n.getLocale(realmId, idUser), clientIp);
    }

    /**
     * The code typed back: the address is confirmed when it is the right one.
     *
     * @return false for a wrong code, one too old, or one tried too often — ask for another then
     * @throws IllegalArgumentException the session is not signed in to this realm
     */
    public static boolean confirm(String realmId, String code, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Confirming an address");
        String address = AppContext.get().getUserService().email(idUser);
        if (!MailCodeActions.spend(session, realmId, MailCodes.Purpose.CONFIRM_ADDRESS, subject(idUser, address), code)) {
            return false;
        }
        AppContext.get().getUserService().updateAccountBlob(realmId, idUser, blob -> blob.withConfirmedAddress(address));
        session.removeAttribute(ATTR_OWED + realmId);
        LogAPI.infoFor("T10", "AddressConfirmation", "[T10] Address of the account " + idUser + " confirmed on " + realmId + ".");
        return true;
    }

    /** The address with the account: changed meanwhile, the code sent to the old one proves nothing. */
    private static String subject(String idUser, String address) {
        return idUser + "\n" + address.toLowerCase(Locale.ROOT);
    }

    // ===== A login held until it is =====

    /** Called by the login that found it owed, or not. */
    static void markOwed(String realmId, HttpSession session, boolean owed) {
        if (owed) {
            session.setAttribute(ATTR_OWED + realmId, Boolean.TRUE);
        } else {
            session.removeAttribute(ATTR_OWED + realmId);
        }
    }

    /** What {@link #markOwed} left — while the login is being opened, before its account is the session's. */
    static boolean isMarked(String realmId, HttpSession session) {
        return session.getAttribute(ATTR_OWED + realmId) != null;
    }

    /** Whether this session is held at its arrival until its address is confirmed. */
    public static boolean isOwed(String realmId, HttpSession session) {
        if (session == null || session.getAttribute(ATTR_OWED + realmId) == null) {
            return false;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        // Confirmed elsewhere, or no longer asked, since the login.
        if (idUser == null || !mail().isAddressRequired(realmId) || AddressRule.isConfirmed(realmId, idUser)) {
            session.removeAttribute(ATTR_OWED + realmId);
            return false;
        }
        return true;
    }

    /** Whether a login held may go on without: the code it asked for could not be sent. */
    public static boolean canGoOnWithout(String realmId, HttpSession session) {
        return isOwed(realmId, session)
                && MailCodeActions.wasOutage(session, realmId, MailCodes.Purpose.CONFIRM_ADDRESS);
    }

    /**
     * Lets this login go on, its address not confirmed: a mail server that is down closes nobody's
     * account. Asked again at the next login.
     *
     * @return false when the code was sent, or none was asked for: it is awaited
     */
    public static boolean goOnWithout(String realmId, HttpSession session) {
        if (!canGoOnWithout(realmId, session)) {
            return false;
        }
        session.removeAttribute(ATTR_OWED + realmId);
        LogAPI.warnFor("T10", "AddressConfirmation", "[T10] The account "
                + ApiSupport.securityContext(realmId, session).getUserId() + " enters " + realmId
                + " without its address confirmed: the message could not be sent.");
        return true;
    }

    // ===== A registration =====

    /** Whether this realm creates an account only once its address is confirmed. */
    public static boolean isRequiredToRegister(String realmId) {
        return mail().isAddressRequired(realmId);
    }

    /**
     * Sends a code to the address of a registration under way in this session.
     *
     * @throws CaptchaRequiredException this realm's captcha has not been passed
     */
    public static MailCodeState requestForRegistration(String realmId, String email, @Nullable String clientIp,
                                                       HttpSession session) {
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        String address = clean(email);
        if (KillSwitch.isEngaged() || !MailAddress.isReachable(address)) {
            return MailCodeState.NOT_AVAILABLE;
        }
        return MailCodeActions.send(session, realmId, MailCodes.Purpose.REGISTRATION, address, address, null,
                I18n.getLocale(session), clientIp);
    }

    /** The code typed back: this session's registration with that address may be committed. */
    public static boolean confirmForRegistration(String realmId, String email, String code, HttpSession session) {
        String address = clean(email);
        if (!MailCodeActions.spend(session, realmId, MailCodes.Purpose.REGISTRATION, address, code)) {
            return false;
        }
        session.setAttribute(ATTR_PROVEN + realmId, address);
        return true;
    }

    /** Whether this session proved that address for a registration here. */
    public static boolean isProvenForRegistration(String realmId, String email, HttpSession session) {
        return session != null && clean(email).equals(session.getAttribute(ATTR_PROVEN + realmId));
    }

    static void forgetProven(String realmId, HttpSession session) {
        if (session != null) {
            session.removeAttribute(ATTR_PROVEN + realmId);
        }
    }

    private static String clean(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static MailService mail() {
        return AppContext.get().getMailService();
    }
}
