package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.AdminEmailChange;
import com.projectt48.T10.enums.T10Step;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.spi.FrontEnd;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.annotation.Nullable;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The installation's administrator: one derived address for every realm whose code gives none, which
 * its holder replaces once with a real one — offered as T10's own steps, beside the second factor.
 */
@Tag("administration")
class InitialAdminEmailTest extends AppContextTestBase {

    // The same as AdminAccountBootstrapTest's: whichever runs first creates the account.
    private static final String PASSWORD = "MotDePasse2024!";

    /** Stand-ins for T10-vaadin's pages: only their classes matter here. */
    static final class EmailPage { }
    static final class OtpPage { }

    private String derived;
    private String idUser;
    private HttpSession session;

    @BeforeEach
    void signInAsTheInstallationsAdministrator() {
        registerSecondHostRealm();
        derived = AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM);
        if (AppContext.get().getUserService().idUserByEmail(derived)
                .filter(id -> AppContext.get().getUserService().realmIds(id).contains(HOST_REALM)).isEmpty()) {
            Accounts.registerAccount(HOST_REALM, derived, "bootstrap-admin", PASSWORD)
                    .orElseThrow(() -> new AssertionError("Creating the test admin account failed"));
        }
        idUser = AppContext.get().getUserService().idUserByEmail(derived).orElseThrow();
        session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, derived, PASSWORD, null, null, session));
        Extensions.replaceFrontEnd(Optional.of(new PagesOnly()));
    }

    @AfterEach
    void giveBackTheDerivedAddress() {
        Extensions.replaceFrontEnd(null);
        BruteForceGuard.recordSuccess("login:" + HOST_REALM + ":" + derived);
        AppContext.get().getUserService().changeEmail(idUser, derived);
        AppContext.get().getBootstrapAdminService().keep(derived);
    }

    @Test
    @DisplayName("One derived address for every realm whose code gives none: the instance's")
    void oneAddressForTheInstallation() {
        assertEquals("admin@test.t10.local", derived, "The tests' instance is \"test\"");
        assertEquals(derived, AdminAccountBootstrap.bootstrapAdminEmail(SECOND_HOST_REALM));
        assertFalse(AdminAccountBootstrap.isBootstrapAdmin(TECHNICAL_REALM, idUser),
                "The technical realm never has one");
    }

    @Test
    @DisplayName("The derived address is replaced once, the identity staying the installation's administrator")
    void replacedOnce() {
        long start = System.currentTimeMillis();
        String real = "vrai-" + UUID.randomUUID() + "@example.com";
        assertTrue(Admin.canChangeInitialAdminEmail(HOST_REALM, session));

        assertEquals(AdminEmailChange.CHANGED, Admin.changeInitialAdminEmail(HOST_REALM, " " + real.toUpperCase() + " ", PASSWORD, session));

        assertEquals(real, AppContext.get().getUserService().email(idUser), "Trimmed and lower-cased");
        assertEquals(real, AdminAccountBootstrap.bootstrapAdminEmail(HOST_REALM), "Kept as the installation's");
        assertEquals(real, AdminAccountBootstrap.bootstrapAdminEmail(SECOND_HOST_REALM));
        assertTrue(AdminAccountBootstrap.isBootstrapAdmin(HOST_REALM, idUser));
        assertFalse(Admin.canChangeInitialAdminEmail(HOST_REALM, session), "Once");
        assertEquals(AdminEmailChange.NOT_ALLOWED,
                Admin.changeInitialAdminEmail(HOST_REALM, "autre-" + UUID.randomUUID() + "@example.com", PASSWORD, session));
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, real, PASSWORD, null, null, new FakeHttpSession()),
                "The new address signs in");

        List<AdminAuditLogger.Entry> recorded = AdminAuditLogger.readAll().stream()
                .filter(entry -> entry.timestampEpochMs() >= start && "admin.email".equals(entry.action()))
                .toList();
        assertEquals(1, recorded.size());
        assertEquals("from=" + derived + " to=" + real, recorded.getFirst().details());
    }

    @Test
    @DisplayName("A wrong password, a non-address, a derived one or a taken one change nothing")
    void refusals() {
        String taken = "pris-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, taken, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();

        assertEquals(AdminEmailChange.INVALID_ADDRESS, Admin.changeInitialAdminEmail(HOST_REALM, "pas-une-adresse", PASSWORD, session));
        assertEquals(AdminEmailChange.INVALID_ADDRESS, Admin.changeInitialAdminEmail(HOST_REALM, "a@b@example.com", PASSWORD, session));
        assertEquals(AdminEmailChange.INVALID_ADDRESS, Admin.changeInitialAdminEmail(HOST_REALM, "moi@t10.local", PASSWORD, session));
        assertEquals(AdminEmailChange.INVALID_ADDRESS, Admin.changeInitialAdminEmail(HOST_REALM, "moi@shop.t10.local", PASSWORD, session));
        assertEquals(AdminEmailChange.ADDRESS_TAKEN, Admin.changeInitialAdminEmail(HOST_REALM, taken, PASSWORD, session));
        assertEquals(AdminEmailChange.NOT_ALLOWED,
                Admin.changeInitialAdminEmail(HOST_REALM, "x-" + UUID.randomUUID() + "@example.com", PASSWORD, new FakeHttpSession()),
                "Nobody signed in");
        // Last: a wrong password holds the next attempts back for a while (BruteForceGuard).
        assertEquals(AdminEmailChange.WRONG_PASSWORD,
                Admin.changeInitialAdminEmail(HOST_REALM, "neuf-" + UUID.randomUUID() + "@example.com", "faux", session));

        assertEquals(derived, AppContext.get().getUserService().email(idUser));
    }

    @Test
    @DisplayName("T10's own steps go to the installation's administrator only, while they apply")
    void stepsWhileTheyApply() {
        assertEquals(List.of(EmailPage.class, OtpPage.class), t10StepViews(idUser));
        assertTrue(Accounts.isRegistrationUsable(HOST_REALM, idUser), "Optional: never in the way of the account");

        Admin.changeInitialAdminEmail(HOST_REALM, "vrai-" + UUID.randomUUID() + "@example.com", PASSWORD, session);
        assertEquals(List.of(OtpPage.class), t10StepViews(idUser), "The address is a real one now");

        String other = Accounts.registerAccount(HOST_REALM, "autre-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        assertEquals(List.of(), t10StepViews(other));
    }

    private static List<Class<?>> t10StepViews(String idUser) {
        return AppContext.get().getRegistrationStepService().stepsFor(HOST_REALM, idUser).stream()
                .map(RegistrationStep::view)
                .filter(view -> view == EmailPage.class || view == OtpPage.class)
                .toList();
    }

    /** A front end that only names the pages of T10's steps. */
    private static final class PagesOnly implements FrontEnd {
        @Override
        public boolean serves(@Nullable Class<?> servletClass) {
            return false;
        }

        @Override
        public void filter(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                           @Nullable HttpSession session, long now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<String> currentTabRealm(@Nullable HttpSession session) {
            return Optional.empty();
        }

        @Override
        public void realmChosen(@Nullable HttpSession session, String realmId) {
        }

        @Override
        public RouteCheck checkRoute(String location, @Nullable HttpSession session) {
            return RouteCheck.UNKNOWN;
        }

        @Override
        public String defaultLandingPath(@Nullable HttpSession session) {
            return "";
        }

        @Override
        public Optional<Class<?>> stepView(T10Step step) {
            return Optional.of(step == T10Step.ADMIN_EMAIL ? EmailPage.class : OtpPage.class);
        }
    }
}
