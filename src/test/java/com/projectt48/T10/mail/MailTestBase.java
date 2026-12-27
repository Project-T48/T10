package com.projectt48.T10.mail;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.realm.T22;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeSmtpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** A realm of its own that sends mail through a fake server, taken away after each test. */
abstract class MailTestBase extends AppContextTestBase {

    static final String MAIL_REALM = "T22";
    static final String GOOD_PASSWORD = "Password-for-tests-1";
    private static final AtomicInteger NEXT = new AtomicInteger();

    FakeSmtpServer smtp;
    String serverId;

    @BeforeEach
    void openMail() {
        synchronized (AppContextTestBase.class) {
            if (!AppContext.get().isRealmRegistered(MAIL_REALM)) {
                AppContext.registerRealm(new AppConfig(T22.class).withAppName("Realm with mail"),
                        AppContext.get().getDatabases(), AppContext.get().getKeyService());
            }
        }
        MailQuota.forgetAll();
        T22.version = request -> null;
        T22.page = null;
        smtp = new FakeSmtpServer();
        serverId = record(settings(smtp.port()), Set.of(MAIL_REALM));
    }

    @AfterEach
    void closeMail() {
        MailActions.servers(HOST_REALM).forEach(server -> MailActions.remove(HOST_REALM, server.serverId()));
        smtp.close();
    }

    static MailServerSettings settings(int port) {
        return new MailServerSettings("localhost", port, MailEncryption.NONE, FakeSmtpServer.USER,
                FakeSmtpServer.PASSWORD, "noreply@example.com", null);
    }

    static String record(MailServerSettings settings, Set<String> realms) {
        MailActions.tryServer(HOST_REALM, null, settings, "trial@example.com", Locale.FRENCH);
        return MailActions.save(HOST_REALM, null, settings, realms);
    }

    static String freshAddress() {
        // The databases outlive the run: an address of its own each time.
        return "mail" + Long.toString(System.currentTimeMillis(), 36) + NEXT.incrementAndGet() + "@example.com";
    }

    /** An account on the realm that sends mail, its address confirmed or not. */
    static String account(String email, boolean confirmed) {
        String idUser = Accounts.registerAccount(MAIL_REALM, email, email.substring(0, email.indexOf('@')), GOOD_PASSWORD)
                .orElseThrow().idUser();
        if (confirmed) {
            AppContext.get().getUserService().updateAccountBlob(MAIL_REALM, idUser, blob -> blob.withConfirmedAddress(email));
        }
        return idUser;
    }

    static String idOf(String email) {
        return Accounts.idUserForRescue(MAIL_REALM, email).map(UserId::idUser).orElse(null);
    }
}
