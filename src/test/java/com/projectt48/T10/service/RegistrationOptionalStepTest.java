package com.projectt48.T10.service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.realm.T17;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.T10.testing.AppContextTestBase;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Steps that may be skipped, steps named for the breadcrumb, steps answered elsewhere — on a realm
 * (T17) that declares a required step then an optional one.
 */
@Tag("registration")
@Tag("slow")
class RegistrationOptionalStepTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    static class Unrelated extends VerticalLayout {
    }

    private RegistrationStepService steps;
    private String idUser;

    @BeforeAll
    static void realm() {
        registerStepsHostRealm();
    }

    @BeforeEach
    void account() {
        steps = AppContext.get().getRegistrationStepService();
        idUser = newAccountOn(STEPS_REALM);
    }

    private static String newAccountOn(String realmId) {
        return Accounts.registerAccount(realmId, "etape-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
    }

    @Test
    @DisplayName("An optional step is offered after the required ones, and an account is usable before it")
    void anOptionalStepIsStillToBeAnswered() {
        assertFalse(Accounts.isRegistrationUsable(STEPS_REALM, idUser), "A required step is still owed");
        assertFalse(Accounts.isRegistrationUsable(STEPS_REALM, " "));
        assertFalse(steps.isUsable(STEPS_REALM, idUser));
        assertTrue(steps.hasUnansweredStep(STEPS_REALM, idUser));

        steps.markCompleted(STEPS_REALM, idUser, RegistrationStep.required(T17.Profile.class));

        // Usable — servlets and tokens are let through — and still something to be offered: this is
        // the difference between the two questions, and what sends the person to the screen.
        assertTrue(steps.isUsable(STEPS_REALM, idUser));
        assertTrue(steps.hasUnansweredStep(STEPS_REALM, idUser));
        assertEquals(T17.Newsletter.class.getName(), steps.nextStepOwedBy(STEPS_REALM, idUser).orElseThrow().id());
        assertEquals(T17.Newsletter.class.getName(),
                Accounts.pendingRegistrationStep(STEPS_REALM, idUser).orElseThrow().id());
        // Two questions, each with its own name: usable (the required ones are answered) holds here.
        assertTrue(Accounts.isRegistrationUsable(STEPS_REALM, idUser));
        // Complete is exactly "nothing pending": the flag and the pending step cannot disagree,
        // since T10 sends this account to the screen.
        assertFalse(Accounts.isRegistrationComplete(STEPS_REALM, idUser));
        assertFalse(Accounts.getUserInfo(STEPS_REALM, idUser).orElseThrow().registrationComplete());
    }

    @Test
    @DisplayName("Skipping an optional step is answering it: offered once, never again")
    void aSkippedStepIsNotOfferedAgain() {
        steps.markCompleted(STEPS_REALM, idUser, RegistrationStep.required(T17.Profile.class));

        steps.skip(STEPS_REALM, idUser, RegistrationStep.optional(T17.Newsletter.class));

        assertFalse(steps.hasUnansweredStep(STEPS_REALM, idUser));
        assertTrue(steps.nextStepOwedBy(STEPS_REALM, idUser).isEmpty());
        assertTrue(Accounts.pendingRegistrationStep(STEPS_REALM, idUser).isEmpty());
        assertTrue(Accounts.isRegistrationComplete(STEPS_REALM, idUser));
        assertTrue(Accounts.getUserInfo(STEPS_REALM, idUser).orElseThrow().registrationComplete());
    }

    @Test
    @DisplayName("The same step finished by two tabs at once is one fact, not an error")
    void twoTabsFinishingTheSameStep() throws Exception {
        RegistrationStep profile = RegistrationStep.required(T17.Profile.class);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(pool.submit(() -> {
                    go.await();
                    steps.markCompleted(STEPS_REALM, idUser, profile);
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> call : calls) {
                call.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertTrue(steps.isUsable(STEPS_REALM, idUser));
    }

    @Test
    @DisplayName("A required step cannot be skipped, whatever calls for it")
    void aRequiredStepCannotBeSkipped() {
        assertThrows(IllegalArgumentException.class,
                () -> steps.skip(STEPS_REALM, idUser, RegistrationStep.required(T17.Profile.class)));

        assertFalse(steps.isUsable(STEPS_REALM, idUser), "Nothing was recorded");
    }

    @Test
    @DisplayName("A realm declaring nothing has nothing unanswered, so nobody is sent anywhere")
    void aRealmWithoutStepsOffersNothing() {
        String other = newAccountOn(HOST_REALM);

        assertFalse(steps.hasUnansweredStep(HOST_REALM, other));
    }

    @Test
    @DisplayName("A step is named by the host's translation key, or by its class when it has none")
    void aStepCanBeTitled() {
        RegistrationStep bare = RegistrationStep.required(T17.Profile.class);
        RegistrationStep titled = bare.titled("hostTexts", "ProfileTitle");

        assertFalse(bare.hasTitle());
        assertNull(bare.titleKey());
        assertTrue(titled.hasTitle());
        assertEquals("hostTexts", titled.bundle());
        assertEquals("ProfileTitle", titled.titleKey());
        // The same step: what it is, and what it asks, do not change with its name.
        assertEquals(bare.id(), titled.id());
        assertTrue(titled.required());
        assertEquals(bare, new RegistrationStep(T17.Profile.class, true));
        // What the realm declares is what the screen shows.
        RegistrationStep declared = steps.declaredBy(STEPS_REALM).get(1);
        assertEquals("NewsletterTitle", declared.titleKey());
    }

    @Test
    @DisplayName("A title needs both its file and its key, or neither")
    void aHalfTitleIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> RegistrationStep.required(T17.Profile.class).titled("hostTexts", null));
        assertThrows(IllegalArgumentException.class,
                () -> RegistrationStep.required(T17.Profile.class).titled(" ", "ProfileTitle"));
        assertFalse(RegistrationStep.required(T17.Profile.class).titled("", "").hasTitle());
    }

    @Test
    @DisplayName("A step answered elsewhere is no longer asked")
    void aStepCanBeDeclaredDoneByTheHost() {
        assertTrue(Accounts.completeRegistrationStep(STEPS_REALM, idUser, T17.Profile.class));

        assertTrue(steps.isUsable(STEPS_REALM, idUser));
        // Only that one: the optional step is still to be offered.
        assertTrue(steps.hasUnansweredStep(STEPS_REALM, idUser));
        // Twice is the same fact.
        assertTrue(Accounts.completeRegistrationStep(STEPS_REALM, idUser, T17.Profile.class));
    }

    @Test
    @DisplayName("A view the realm does not declare is a mistake, said loudly, and records nothing")
    void anUndeclaredViewIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.completeRegistrationStep(STEPS_REALM, idUser, Unrelated.class));
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.completeRegistrationStep(STEPS_REALM, idUser, null));

        assertFalse(steps.isUsable(STEPS_REALM, idUser));
    }

    @Test
    @DisplayName("An identity with no account on the realm has nothing to answer there")
    void anAccountElsewhereIsNotRecorded() {
        String onlyOnAnotherRealm = newAccountOn(HOST_REALM);

        assertFalse(Accounts.completeRegistrationStep(STEPS_REALM, onlyOnAnotherRealm, T17.Profile.class));
        assertEquals(0, Accounts.completeRegistration(STEPS_REALM, onlyOnAnotherRealm));
        assertFalse(Accounts.completeRegistrationStep(STEPS_REALM, null, T17.Profile.class));
        assertEquals(0, Accounts.completeRegistration(STEPS_REALM, " "));
        assertFalse(Accounts.completeRegistrationStep(null, idUser, T17.Profile.class));

        assertFalse(steps.isUsable(STEPS_REALM, idUser), "Another identity's call changed nothing here");
    }

    @Test
    @DisplayName("Declaring the whole registration done answers every step, once")
    void aWholeRegistrationCanBeDeclaredDone() {
        // The account owes both; one is answered the usual way before the host steps in.
        steps.markCompleted(STEPS_REALM, idUser, RegistrationStep.required(T17.Profile.class));

        assertEquals(1, Accounts.completeRegistration(STEPS_REALM, idUser), "Only the step still open is counted");
        assertFalse(steps.hasUnansweredStep(STEPS_REALM, idUser));
        assertEquals(0, Accounts.completeRegistration(STEPS_REALM, idUser), "Nothing left to answer");

        String untouched = newAccountOn(STEPS_REALM);
        assertEquals(2, Accounts.completeRegistration(STEPS_REALM, untouched));
        assertTrue(steps.isUsable(STEPS_REALM, untouched));
    }

    @Test
    @DisplayName("Erasing the account forgets what it answered, skipped steps too")
    void erasureForgetsASkippedStep() {
        Accounts.completeRegistration(STEPS_REALM, idUser);

        steps.forget(STEPS_REALM, idUser);

        assertTrue(steps.hasUnansweredStep(STEPS_REALM, idUser));
        assertFalse(steps.isUsable(STEPS_REALM, idUser));
    }
}
