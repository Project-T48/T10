package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.functions.TotpSecret;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.security.HandOffRegistry;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.apache.commons.codec.binary.Base32;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A second factor that has to go — too short, or demanded by an administrator or the application: the
 * login that uses it is held until another is set up, and the old one is asked until then.
 */
@Tag("credentials")
@Tag("slow")
class SecondFactorRenewalTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @AfterEach
    void ownAlgorithm() {
        Realms.setOtpAlgorithm(HOST_REALM, OtpAlgorithm.SHA1);
    }

    private record Holder(String realmId, String email, String idUser, String secret) {
    }

    private static String weakSecret() {
        Base32 base32 = new Base32();
        return base32.encodeAsString(base32.encode(new byte[]{12, 34}));
    }

    private static Holder holder(String realmId, String secret) {
        String email = "otp-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD, secret)
                .orElseThrow().idUser();
        return new Holder(realmId, email, idUser, secret);
    }

    private static String code(String secret, int stepsAhead) {
        return TotpSecret.parse(secret).generator()
                .at(Instant.now().getEpochSecond() + (long) stepsAhead * TotpSecret.PERIOD_SECONDS);
    }

    /** Password, then a code — of the step after for a second login, a code being good once. */
    private static AuthResult login(Holder holder, String secret, int stepsAhead, HttpSession session) {
        assertInstanceOf(AuthResult.AwaitingOtp.class,
                Auth.login(holder.realmId(), holder.email(), PASSWORD, null, null, session));
        return Auth.verifyOtp(holder.realmId(), code(secret, stepsAhead), null, null, session);
    }

    private static HttpSession admin(String realmId) {
        HttpSession session = new FakeHttpSession();
        String email = "admin-" + UUID.randomUUID() + "@example.com";
        Admin.registerAdminAccount(realmId, email, "a-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        signedIn(Auth.login(realmId, email, PASSWORD, null, null, session), realmId, session);
        return session;
    }

    @Test
    @DisplayName("A two-byte secret holds the login until it is replaced, and opens nothing before")
    void weakSecretIsReplaced() {
        Holder holder = holder(HOST_REALM, weakSecret());
        HttpSession session = new FakeHttpSession();
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class,
                login(holder, holder.secret(), 0, session));
        assertEquals(HandOffStep.SECOND_FACTOR_RENEWAL, held.step());
        assertTrue(Otp.isRenewalDue(HOST_REALM, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertThrows(IllegalStateException.class, () -> Arrival.done(HOST_REALM, session));
        assertFalse(Otp.renew(HOST_REALM, weakSecret(), session), "Another weak one replaces nothing");
        assertTrue(Otp.isUseOtp(HOST_REALM, holder.idUser()));

        String fresh = Otp.generateNewOtpSecret(HOST_REALM);
        assertTrue(Otp.verifyTemporaryOtp(fresh, code(fresh, 0)));
        assertTrue(Otp.renew(HOST_REALM, fresh, session));
        assertFalse(Otp.isRenewalDue(HOST_REALM, session));
        assertThrows(IllegalStateException.class, () -> Otp.renew(HOST_REALM, fresh, session), "Once");

        HttpSession next = new FakeHttpSession();
        accepted(login(holder, fresh, 1, next));
        assertFalse(Otp.isRenewalDue(HOST_REALM, next));
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                login(holder, holder.secret(), 1, new FakeHttpSession()), "The old one opens nothing any more");
    }

    @Test
    @DisplayName("A demand on one account reaches it alone, and only from an administrator")
    void demandOnOneAccount() throws InterruptedException {
        Holder holder = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        Holder other = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        HttpSession visitor = new FakeHttpSession();
        accepted(login(holder, holder.secret(), 0, visitor));
        assertFalse(Otp.isRenewalDue(HOST_REALM, visitor));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.demandSecondFactorRenewal(HOST_REALM, other.idUser(), visitor));
        Thread.sleep(2);

        HttpSession admin = admin(HOST_REALM);
        assertTrue(Admin.demandSecondFactorRenewal(HOST_REALM, holder.idUser(), admin));
        assertFalse(Admin.demandSecondFactorRenewal(HOST_REALM, "personne", admin));

        HttpSession next = new FakeHttpSession();
        accepted(login(holder, holder.secret(), 1, next));
        assertTrue(Otp.isRenewalDue(HOST_REALM, next));
        HttpSession untouched = new FakeHttpSession();
        accepted(login(other, other.secret(), 0, untouched));
        assertFalse(Otp.isRenewalDue(HOST_REALM, untouched));
    }

    @Test
    @DisplayName("A second factor taken away meanwhile owes nothing any more")
    void takenAwayMeanwhile() {
        Holder holder = holder(HOST_REALM, weakSecret());
        HttpSession session = new FakeHttpSession();
        accepted(login(holder, holder.secret(), 0, session));
        assertTrue(Otp.isRenewalDue(HOST_REALM, session));
        Otp.updateTwoFactorSecretWithoutProof(HOST_REALM, holder.idUser(), null);
        assertFalse(Otp.isRenewalDue(HOST_REALM, session));
    }

    @Test
    @DisplayName("A realm's demand reaches those set up before it; the application may reach every realm")
    void realmAndInstallation() throws InterruptedException {
        Holder here = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        Holder there = holder(SECOND_HOST_REALM, Otp.generateNewOtpSecret(SECOND_HOST_REALM));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.emergencySecondFactorRenewal(SECOND_HOST_REALM, new FakeHttpSession()));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.emergencySecondFactorRenewalEverywhere(admin(HOST_REALM)), "Not a realm administrator's");
        Thread.sleep(2);
        assertTrue(Admin.emergencySecondFactorRenewal(SECOND_HOST_REALM, admin(SECOND_HOST_REALM)) >= 1);

        HttpSession session = new FakeHttpSession();
        accepted(login(there, there.secret(), 0, session));
        assertTrue(Otp.isRenewalDue(SECOND_HOST_REALM, session));
        HttpSession elsewhere = new FakeHttpSession();
        accepted(login(here, here.secret(), 0, elsewhere));
        assertFalse(Otp.isRenewalDue(HOST_REALM, elsewhere));

        assertTrue(Otp.demandRenewalEverywhere() >= 2);
        HttpSession next = new FakeHttpSession();
        accepted(login(here, here.secret(), 1, next));
        assertTrue(Otp.isRenewalDue(HOST_REALM, next));

        Thread.sleep(2);
        Holder later = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        HttpSession after = new FakeHttpSession();
        accepted(login(later, later.secret(), 0, after));
        assertFalse(Otp.isRenewalDue(HOST_REALM, after), "Set up since");
    }

    @Test
    @DisplayName("The realm's algorithm is for the next second factors; those set up keep theirs")
    void algorithmOfTheRealm() {
        Holder before = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        Realms.setOtpAlgorithm(HOST_REALM, OtpAlgorithm.SHA512);
        assertEquals("SHA512", AppContext.get().getRealmConfigOverrideService().getOverride(HOST_REALM)
                .orElseThrow().otpAlgorithm(), "Stored, not only live");
        Holder since = holder(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM));
        assertEquals(OtpAlgorithm.SHA1, TotpSecret.parse(before.secret()).algorithm());
        assertEquals(OtpAlgorithm.SHA512, TotpSecret.parse(since.secret()).algorithm());
        assertNotEquals(0, Otp.generateOtpQrCode(HOST_REALM, "u", since.secret()).length);

        accepted(login(before, before.secret(), 0, new FakeHttpSession()));
        accepted(login(since, since.secret(), 0, new FakeHttpSession()));
    }

    @Test
    @DisplayName("Gone through in a browser for another client, the renewal is owed there too, and done for both")
    void renewedInABrowserForAnotherClient() {
        Holder holder = holder(HOST_REALM, weakSecret());
        HttpSession client = new FakeHttpSession();
        accepted(login(holder, holder.secret(), 0, client));
        HandOffRegistry.HandOff handOff = HandOffRegistry.open(HOST_REALM, client, HandOffStep.SECOND_FACTOR_RENEWAL);
        HttpSession browser = new FakeHttpSession();

        assertEquals(HandOff.Lending.LENT, HandOff.lend(handOff.code(), browser));
        assertTrue(Otp.isRenewalDue(HOST_REALM, browser), "What the client owes, the browser is asked");
        assertThrows(IllegalStateException.class, () -> Arrival.done(HOST_REALM, browser));
        assertTrue(Otp.renew(HOST_REALM, Otp.generateNewOtpSecret(HOST_REALM), browser));
        Arrival.done(HOST_REALM, browser);

        assertFalse(Otp.isRenewalDue(HOST_REALM, client));
        assertTrue(Auth.isAuthenticated(HOST_REALM, client));
    }
}
