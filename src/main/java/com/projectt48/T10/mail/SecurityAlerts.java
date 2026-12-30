package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Tells an account's holder what just happened to it — on a realm that sends mail, always: nobody can
 * turn these off, or whoever steals an account would. Sent after the fact, in the background: a server
 * that is down slows nothing and undoes nothing.
 */
public final class SecurityAlerts {

    /** Failed logins that make one message… */
    static final int FAILURES = 5;
    /** …counted over this long… */
    private static final long FAILURES_WINDOW_MS = TimeUnit.HOURS.toMillis(1);
    /** …and no other before this long. */
    private static final long FAILURES_SILENCE_MS = TimeUnit.HOURS.toMillis(6);

    private static final ExecutorService SENDER = Executors.newVirtualThreadPerTaskExecutor();
    private static final Map<String, Failures> FAILED = new ConcurrentHashMap<>();

    static {
        PeriodicTask.every("t10-failed-logins-cleaner", 1, 1, TimeUnit.HOURS,
                () -> FAILED.values().removeIf(failures -> failures.isOver(System.currentTimeMillis())));
    }

    private SecurityAlerts() {
        // utility class
    }

    private record Failures(int count, long firstAt, long toldAt) {
        boolean isOver(long now) {
            return now - firstAt > FAILURES_WINDOW_MS && now - toldAt > FAILURES_SILENCE_MS;
        }
    }

    /** Something was done to this account on this realm. Never fails what called it. */
    public static void tell(String realmId, String idUser, MailType type) {
        tell(realmId, idUser, type, currentDevice(), 0);
    }

    static void tell(String realmId, String idUser, MailType type, @Nullable String device, int failures) {
        try {
            MailService mail = AppContext.get().getMailService();
            if (idUser == null || !mail.isAvailable(realmId)) {
                return;
            }
            SENDER.submit(() -> send(mail, realmId, idUser, type, device, failures));
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "SecurityAlerts", "[T10] Alert " + type + " not sent on " + realmId + ": " + failure.getMessage());
        }
    }

    /** The same on every realm of the account — one message, by the first that sends mail. */
    public static void tellEverywhere(String idUser, MailType type) {
        try {
            MailService mail = AppContext.get().getMailService();
            AppContext.get().getUserService().realmIds(idUser).stream()
                    .filter(realmId -> AppContext.get().isRealmRegistered(realmId) && mail.isAvailable(realmId))
                    .findFirst().ifPresent(realmId -> tell(realmId, idUser, type));
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "SecurityAlerts", "[T10] Alert " + type + " not sent: " + failure.getMessage());
        }
    }

    private static void send(MailService mail, String realmId, String idUser, MailType type, @Nullable String device,
                             int failures) {
        try {
            String address = AppContext.get().getUserService().email(idUser);
            if (!MailAddress.isReachable(address)) {
                return;
            }
            String name = AppContext.get().getUserService().username(realmId, idUser);
            if (!mail.send(realmId, type, address, I18n.getLocale(realmId, idUser),
                    MailData.alert(name, device, failures)).isAccepted()) {
                LogAPI.warnFor("T10", "SecurityAlerts", "[T10] Alert " + type + " to the account " + idUser + " not sent on "
                        + realmId + ".");
            }
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "SecurityAlerts", "[T10] Alert " + type + " to the account " + idUser + " not sent on "
                    + realmId + ": " + failure.getMessage());
        }
    }

    /** A wrong password, code or rescue key on this account: said once for several, so that an attack fills no mailbox. */
    public static void loginFailed(String realmId, @Nullable String idUser) {
        if (idUser == null) {
            return;
        }
        long now = System.currentTimeMillis();
        int[] told = new int[1];
        FAILED.compute(realmId + "\n" + idUser, (key, before) -> {
            told[0] = 0;
            Failures counted = before == null || now - before.firstAt() > FAILURES_WINDOW_MS
                    ? new Failures(1, now, before == null ? 0 : before.toldAt())
                    : new Failures(before.count() + 1, before.firstAt(), before.toldAt());
            if (counted.count() >= FAILURES && now - counted.toldAt() > FAILURES_SILENCE_MS) {
                told[0] = counted.count();
                return new Failures(0, now, now);
            }
            return counted;
        });
        if (told[0] > 0) {
            tell(realmId, idUser, MailType.FAILED_LOGINS, currentDevice(), told[0]);
        }
    }

    /** What the request being served says of where it comes from: a REST client's name, or the browser. */
    static @Nullable String currentDevice() {
        try {
            HttpSession session = CurrentHttpRequest.session();
            if (session != null && session.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel) {
                return channel.client() != null ? channel.client() : channel.name();
            }
            return BrowserContext.current();
        } catch (RuntimeException ended) {
            return null;
        }
    }
}
