package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailCodeState;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** What T10's API does with codes: send one, spend one, and what a recovery needs to know of its own. */
public final class MailCodeActions {

    private static final ExecutorService SENDER = Executors.newVirtualThreadPerTaskExecutor();

    private MailCodeActions() {
        // utility class
    }

    /** See MailCodes#send. */
    public static MailCodeState send(HttpSession session, String realmId, MailCodes.Purpose purpose, String subject,
                                     String address, @Nullable String name, Locale language, @Nullable String clientIp) {
        return MailCodes.send(AppContext.get().getMailService(), session, realmId, purpose, subject, address, name,
                language, clientIp);
    }

    /** Whether this is the code this session asked for this — used up when it is. */
    public static boolean spend(HttpSession session, String realmId, MailCodes.Purpose purpose, String subject,
                                @Nullable String code) {
        boolean right = MailCodes.of(session, realmId, purpose).map(asked -> asked.matches(subject, code, true))
                .orElse(false);
        if (right) {
            MailCodes.forget(session, realmId, purpose);
        }
        return right;
    }

    public static boolean wasOutage(HttpSession session, String realmId, MailCodes.Purpose purpose) {
        return MailCodes.of(session, realmId, purpose)
                .map(asked -> asked.standing() == MailCodes.Standing.OUTAGE).orElse(false);
    }

    /**
     * Starts the message of a forgotten password. Everything that depends on the account happens in the
     * background: the answer, and the time it takes, are the same whether there is one or not.
     *
     * @param guardId the account, or what stands for it when there is none
     * @param idUser null when no account answers to the address
     * @return false when a limit is reached, for an address nobody has as for any other
     */
    public static boolean startRecovery(HttpSession session, String realmId, String guardId, @Nullable String idUser,
                                        String address, @Nullable String clientIp) {
        MailCodes.Purpose purpose = MailCodes.Purpose.FORGOTTEN_PASSWORD;
        if (!MailQuota.take(realmId, address, clientIp, false)) {
            LogAPI.warnFor("T10", "MailCodeActions", "[T10] Code not sent on " + realmId
                    + " (forgotten password): too many asked for within the hour.");
            if (MailCodes.of(session, realmId, purpose).filter(asked -> asked.isFor(guardId)).isEmpty()) {
                MailCodes.open(session, realmId, purpose, guardId, MailCodes.Standing.LIMITED);
            }
            return false;
        }
        MailCodes.Code asked = MailCodes.open(session, realmId, purpose, guardId, MailCodes.Standing.UNDER_WAY);
        MailService mail = AppContext.get().getMailService();
        SENDER.submit(() -> {
            try {
                if (idUser == null) {
                    asked.standing(MailCodes.Standing.NO_ACCOUNT);
                } else if (!AddressRule.isConfirmed(realmId, idUser)) {
                    asked.standing(MailCodes.Standing.NOT_CONFIRMED);
                } else {
                    MailCodes.deliver(mail, asked, realmId, purpose, AppContext.get().getUserService().email(idUser),
                            AppContext.get().getUserService().username(realmId, idUser),
                            com.projectt48.T10.functions.I18n.getLocale(realmId, idUser));
                }
            } catch (RuntimeException failure) {
                LogAPI.warnFor("T10", "MailCodeActions", "[T10] Message of a forgotten password not sent on " + realmId + ": "
                        + failure.getMessage());
            }
        });
        return true;
    }

    /**
     * Why this recovery may do without the code — null when it may not, the ordinary case. A limit reached
     * is no reason: asking for too many codes would otherwise be a way around them.
     */
    public static @Nullable String whyWithoutCode(HttpSession session, String realmId, String guardId) {
        if (!AppContext.get().getMailService().isAvailable(realmId)) {
            return "this realm sends no mail";
        }
        MailCodes.Standing standing = MailCodes.of(session, realmId, MailCodes.Purpose.FORGOTTEN_PASSWORD)
                .filter(asked -> asked.isFor(guardId)).map(MailCodes.Code::standing).orElse(null);
        if (standing == MailCodes.Standing.OUTAGE) {
            return "the message could not be sent";
        }
        return standing == MailCodes.Standing.NOT_CONFIRMED ? "its address was never confirmed" : null;
    }

    /** Whether this is the code of this recovery; {@code spend} uses it up. */
    public static boolean isRecoveryCode(HttpSession session, String realmId, String guardId, @Nullable String code,
                                         boolean spend) {
        return MailCodes.of(session, realmId, MailCodes.Purpose.FORGOTTEN_PASSWORD)
                .map(asked -> asked.matches(guardId, code, spend)).orElse(false);
    }

    public static void endRecovery(HttpSession session, String realmId) {
        MailCodes.forget(session, realmId, MailCodes.Purpose.FORGOTTEN_PASSWORD);
    }
}
