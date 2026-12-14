package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.exceptions.PasswordUnchangedException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.EffectivePasswordPolicy;
import com.projectt48.T10.records.AccountBlob;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A password that has to go — too old, demanded by an administrator, or swept by an emergency: only
 * a login by password asks, nothing opens before it is replaced, and replacing it takes a rescue key.
 */
@Tag("credentials")
@Tag("slow")
class PasswordRotationTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String NEW_PASSWORD = "NouveauSecret2025!";
    private static final long DAY = 24L * 60 * 60 * 1000;

    private String email;
    private String idUser;
    private HttpSession session;

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void account() {
        email = "rotation-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        session = new FakeHttpSession();
    }

    @AfterEach
    void dropWhatTheseTestsStored() {
        // Left behind, the rule or the emergency would reach every later test class in this JVM.
        Accounts.resetPasswordPolicyOverride(HOST_REALM);
        AppContext.get().getPasswordPolicyOverrideService().declareEmergency(SECOND_HOST_REALM, 0L);
    }

    private static UserDataBase accounts() {
        T10Databases databases = AppContext.get().getDatabases();
        return new UserDataBase(databases.accounts(), databases.vault());
    }

    private void rotationOfThirtyDays() {
        Accounts.setPasswordPolicyOverride(HOST_REALM, 0, false, false, false, null, PasswordRotation.DAYS_30);
    }

    private void passwordWrittenDaysAgo(int days) {
        accounts().storeAccountBlob(HOST_REALM, idUser,
                AccountBlob.EMPTY.withPasswordChangedAt(System.currentTimeMillis() - days * DAY));
    }

    /** Credentials accepted; the session left where the login puts it — at its arrival if it owes one. */
    private void login() {
        accepted(Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    private String adminOf(String realmId, HttpSession adminSession) {
        String adminEmail = "admin-" + UUID.randomUUID() + "@example.com";
        String admin = Admin.registerAdminAccount(realmId, adminEmail, "a-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        signedIn(Auth.login(realmId, adminEmail, PASSWORD, null, null, adminSession), realmId, adminSession);
        return admin;
    }

    @Test
    @DisplayName("Without a rotation, an old password logs in as ever")
    void noRotationAsksNothing() {
        passwordWrittenDaysAgo(4000);
        login();
        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, session));
    }

    @Test
    @DisplayName("A password younger than the rotation logs in as ever")
    void youngPasswordPasses() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(29);
        login();
        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, session));
    }

    @Test
    @DisplayName("A password past the rotation holds the login in the arrival, ahead of the orders")
    void oldPasswordHoldsTheArrival() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(31);
        login();
        assertTrue(Accounts.isPasswordChangeDue(HOST_REALM, session));
        assertTrue(Arrival.isDue(HOST_REALM, session));
        assertEquals(Optional.of(HandOffStep.PASSWORD_ROTATION), Arrival.dueStep(HOST_REALM, session));
    }

    @Test
    @DisplayName("A new account starts with the date of its password")
    void newAccountHasItsDate() {
        assertTrue(accounts().findAccountBlob(HOST_REALM, idUser).knowsPasswordAge());
    }

    @Test
    @DisplayName("An account of unknown age is not forced: its clock starts at this login")
    void unknownAgeStartsTheClock() {
        accounts().storeAccountBlob(HOST_REALM, idUser, AccountBlob.EMPTY);
        rotationOfThirtyDays();
        login();
        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, session));
        assertTrue(accounts().findAccountBlob(HOST_REALM, idUser).knowsPasswordAge());
    }

    @Test
    @DisplayName("Without a rotation, the clock of an unknown age does not start")
    void unknownAgeStaysUnknownWithoutARotation() {
        accounts().storeAccountBlob(HOST_REALM, idUser, AccountBlob.EMPTY);
        login();
        assertFalse(accounts().findAccountBlob(HOST_REALM, idUser).knowsPasswordAge());
    }

    @Test
    @DisplayName("Replacing it takes a rescue key: no key, no change — a wrong one, no change")
    void replacingTakesARescueKey() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(31);
        login();
        assertThrows(IdentityProofRefusedException.class,
                () -> Accounts.rotatePassword(HOST_REALM, NEW_PASSWORD, NEW_PASSWORD, session));
        assertFalse(Accounts.giveRotationKey(HOST_REALM, "pas-une-cle", session));
        assertFalse(Accounts.isRotationKeyGiven(HOST_REALM, session));
        assertTrue(Accounts.isPasswordChangeDue(HOST_REALM, session), "Nothing was replaced");
    }

    @Test
    @DisplayName("The key given, a new password frees the session and is the one that logs in")
    void aNewPasswordFreesTheSession() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(31);
        login();
        String key = rescueKeyOf(HOST_REALM, session);
        assertTrue(Accounts.giveRotationKey(HOST_REALM, key, session));
        Accounts.rotatePassword(HOST_REALM, NEW_PASSWORD, NEW_PASSWORD, session);

        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, session));
        assertFalse(Accounts.isRotationKeyGiven(HOST_REALM, session), "One key, one change");
        assertTrue(Arrival.isDue(HOST_REALM, session),
                "The connection replacing it stays, still at its arrival: the first keys come next");
        HttpSession next = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, NEW_PASSWORD, null, null, next), HOST_REALM, next);
        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, next), "A new password starts a new life");
    }

    @Test
    @DisplayName("The password that has to go cannot replace itself, and the key stays spent for the retry")
    void itCannotReplaceItself() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(31);
        login();
        assertTrue(Accounts.giveRotationKey(HOST_REALM, rescueKeyOf(HOST_REALM, session), session));
        assertThrows(PasswordUnchangedException.class,
                () -> Accounts.rotatePassword(HOST_REALM, PASSWORD, PASSWORD, session));
        assertTrue(Accounts.isPasswordChangeDue(HOST_REALM, session));
        assertTrue(Accounts.isRotationKeyGiven(HOST_REALM, session));
        Accounts.rotatePassword(HOST_REALM, NEW_PASSWORD, NEW_PASSWORD, session);
        assertFalse(Accounts.isPasswordChangeDue(HOST_REALM, session));
    }

    @Test
    @DisplayName("A session that owes nothing cannot change a password this way")
    void nothingDueNothingChanged() {
        login();
        assertThrows(IllegalStateException.class,
                () -> Accounts.giveRotationKey(HOST_REALM, rescueKeyOf(HOST_REALM, session), session));
        assertThrows(IllegalStateException.class,
                () -> Accounts.rotatePassword(HOST_REALM, NEW_PASSWORD, NEW_PASSWORD, session));
    }

    @Test
    @DisplayName("A single request with a password that has to go opens no session")
    void aSingleRequestOpensNothing() {
        rotationOfThirtyDays();
        passwordWrittenDaysAgo(31);
        AuthResult result = Auth.authenticateRequest(HOST_REALM, email, PASSWORD, null, () -> {
            throw new AssertionError("No session may be asked for");
        });
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class, result);
        assertEquals(HandOffStep.PASSWORD_ROTATION, held.step(), "What the servlet filter refuses");
        assertTrue(Accounts.isPasswordExpired(HOST_REALM, idUser));
    }

    @Test
    @DisplayName("An administrator's demand closes the connection and holds the next login, rotation or not")
    void aDemandClosesAndHolds() {
        HttpSession adminSession = new FakeHttpSession();
        adminOf(HOST_REALM, adminSession);
        login();
        assertTrue(Admin.demandPasswordRotation(HOST_REALM, idUser, adminSession));

        assertTrue(Accounts.isPasswordExpired(HOST_REALM, idUser));
        HttpSession next = new FakeHttpSession();
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, next));
        assertEquals(HandOffStep.PASSWORD_ROTATION, held.step());
        assertTrue(Accounts.isPasswordChangeDue(HOST_REALM, next));

        assertTrue(Accounts.giveRotationKey(HOST_REALM, rescueKeyOf(HOST_REALM, next), next));
        Accounts.rotatePassword(HOST_REALM, NEW_PASSWORD, NEW_PASSWORD, next);
        assertFalse(Accounts.isPasswordExpired(HOST_REALM, idUser), "The demand is answered");
    }

    @Test
    @DisplayName("Only an administrator of the realm demands, and an unknown account is not demanded of")
    void onlyAnAdministratorDemands() {
        login();
        assertThrows(IllegalArgumentException.class, () -> Admin.demandPasswordRotation(HOST_REALM, idUser, session));
        assertThrows(IllegalArgumentException.class, () -> Admin.emergencyPasswordRotation(HOST_REALM, session));
        HttpSession adminSession = new FakeHttpSession();
        adminOf(HOST_REALM, adminSession);
        assertFalse(Admin.demandPasswordRotation(HOST_REALM, "personne", adminSession));
    }

    @Test
    @DisplayName("An emergency reaches every password written before it, the administrator's included")
    void anEmergencyReachesEveryPassword() throws InterruptedException {
        HttpSession adminSession = new FakeHttpSession();
        String admin = adminOf(SECOND_HOST_REALM, adminSession);
        String user = Accounts.registerAccount(SECOND_HOST_REALM, "e-" + email, "e-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();
        Thread.sleep(2);

        assertTrue(Admin.emergencyPasswordRotation(SECOND_HOST_REALM, adminSession) >= 2);

        assertTrue(Accounts.isPasswordExpired(SECOND_HOST_REALM, user));
        assertTrue(Accounts.isPasswordExpired(SECOND_HOST_REALM, admin));
        assertFalse(Accounts.isPasswordExpired(HOST_REALM, idUser), "Another realm is not touched");
        Thread.sleep(2);
        String later = Accounts.registerAccount(SECOND_HOST_REALM, "l-" + email, "l-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();
        assertFalse(Accounts.isPasswordExpired(SECOND_HOST_REALM, later), "A password written after it stands");
    }

    @Test
    @DisplayName("An emergency reaches an account of unknown age too")
    void anEmergencyReachesAnUnknownAge() throws InterruptedException {
        accounts().storeAccountBlob(HOST_REALM, idUser, AccountBlob.EMPTY);
        AppContext.get().getPasswordPolicyOverrideService().declareEmergency(HOST_REALM, System.currentTimeMillis());
        try {
            assertTrue(Accounts.isPasswordExpired(HOST_REALM, idUser));
        } finally {
            AppContext.get().getPasswordPolicyOverrideService().declareEmergency(HOST_REALM, 0L);
        }
    }

    @Test
    @DisplayName("An administrator shortens what the code declares, never lengthens it")
    void theShorterOfTheTwo() {
        PasswordPolicySupport declared = new PasswordPolicySupport() {
            @Override
            public PasswordRotation passwordRotation() {
                return PasswordRotation.DAYS_90;
            }
        };
        assertEquals(PasswordRotation.DAYS_30, new EffectivePasswordPolicy(declared, overrideOf(30)).passwordRotation());
        assertEquals(PasswordRotation.DAYS_90, new EffectivePasswordPolicy(declared, overrideOf(180)).passwordRotation());
        assertEquals(PasswordRotation.DAYS_90, new EffectivePasswordPolicy(declared, overrideOf(0)).passwordRotation());
        assertEquals(PasswordRotation.DAYS_60, new EffectivePasswordPolicy(new PasswordPolicySupport() {
        }, overrideOf(60)).passwordRotation());
    }

    private static PasswordPolicyOverride overrideOf(int days) {
        return new PasswordPolicyOverride(HOST_REALM, 0, false, false, false, null, days);
    }

    @Test
    @DisplayName("A stored rotation of no version reads as none, and an override with one is not empty")
    void storedRotationReads() {
        assertEquals(PasswordRotation.NONE, overrideOf(42).rotation());
        assertTrue(overrideOf(42).isEmpty());
        assertFalse(overrideOf(90).isEmpty());
    }

    @Test
    @DisplayName("Saving the rule without a rotation keeps the one stored")
    void theOlderCallKeepsTheRotation() {
        rotationOfThirtyDays();
        Accounts.setPasswordPolicyOverride(HOST_REALM, 20, false, false, false, null);
        assertEquals(PasswordRotation.DAYS_30, Accounts.getPasswordPolicy(HOST_REALM).passwordRotation());
    }

    @Test
    @DisplayName("A part of another realm needs a finished connection there, with its role")
    void holdsConnectionAsksTheOtherRealm() {
        assertFalse(Auth.holdsConnection(HOST_REALM, null, session), "Anonymous");
        login();
        assertFalse(Auth.holdsConnection(HOST_REALM, null, session), "Its arrival is still owed: the first keys");
        Arrival.done(HOST_REALM, session);
        assertTrue(Auth.holdsConnection(HOST_REALM, null, session));
        assertTrue(Auth.holdsConnection(HOST_REALM, com.projectt48.T10.security.T10Permissions.ACCESS, session));
        assertFalse(Auth.holdsConnection(HOST_REALM, com.projectt48.T10.security.T10Permissions.ACCOUNTS_MANAGE, session), "Not its permission");
        assertFalse(Auth.holdsConnection(SECOND_HOST_REALM, null, session), "Another realm");
        assertFalse(Auth.holdsConnection("inconnu", null, session), "No such realm");
        Auth.logout(HOST_REALM, session);
        assertFalse(Auth.holdsConnection(HOST_REALM, null, session), "Logged out");
    }
}
