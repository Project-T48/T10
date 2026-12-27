package com.projectt48.T10.mail;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.AddressConfirmation;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.AdminEmailChange;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("slow")
class InitialAdminCodeTest extends MailTestBase {

    // The same as InitialAdminEmailTest's: whichever runs first creates the account.
    private static final String ADMIN_PASSWORD = "MotDePasse2024!";

    @Test
    @DisplayName("Where mail is sent, the administrator's new address is taken once its code is given back")
    void codeFirst() {
        MailActions.save(HOST_REALM, serverId, settings(smtp.port()).withPassword(null), Set.of(MAIL_REALM, HOST_REALM));
        String derived = AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM);
        if (AppContext.get().getUserService().idUserByEmail(derived)
                .filter(id -> AppContext.get().getUserService().realmIds(id).contains(HOST_REALM)).isEmpty()) {
            Accounts.registerAccount(HOST_REALM, derived, "bootstrap-admin", ADMIN_PASSWORD).orElseThrow();
        }
        String idUser = AppContext.get().getUserService().idUserByEmail(derived).orElseThrow();
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, derived, ADMIN_PASSWORD, null, null, session), HOST_REALM, session);
        String real = freshAddress();
        try {
            assertEquals(AdminEmailChange.CODE_SENT,
                    Admin.changeInitialAdminEmail(HOST_REALM, real, ADMIN_PASSWORD, session));
            assertEquals(derived, AppContext.get().getUserService().email(idUser), "Nothing changed yet");
            String code = smtp.awaitTo(real, 1).code();
            assertEquals(AdminEmailChange.WRONG_CODE,
                    Admin.changeInitialAdminEmail(HOST_REALM, freshAddress(), ADMIN_PASSWORD, code, session),
                    "Another address than the one written to");
            assertEquals(AdminEmailChange.CHANGED,
                    Admin.changeInitialAdminEmail(HOST_REALM, real, ADMIN_PASSWORD, code, session));
            assertEquals(real, AppContext.get().getUserService().email(idUser));
            assertTrue(AddressConfirmation.isConfirmed(HOST_REALM, idUser));
        } finally {
            AppContext.get().getUserService().changeEmail(idUser, derived);
            AppContext.get().getBootstrapAdminService().keep(derived);
        }
    }
}
