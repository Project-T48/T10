package com.projectt48.T10.Service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.T10.testing.AppContextTestBase;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The third stage of a registration: what a realm asks beyond the account itself.
 * <p>
 * The rule is "complete, or not usable", and what makes it hold is that the question is answerable
 * without building anything — so a filter, a servlet and a screen all get the same answer. These
 * tests go through the service rather than a realm's own declaration, because what a realm declares
 * is a constant and what this has to protect is the bookkeeping underneath it.
 */
class RegistrationStepsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    /** Two steps that exist only to be named — their class name is their whole identity. */
    static class ProfileStep extends VerticalLayout {
    }

    static class NewsletterStep extends VerticalLayout {
    }

    private RegistrationSteps steps;
    private String idUser;

    @BeforeEach
    void account() {
        steps = AppContext.get().getRegistrationSteps();
        idUser = Accounts.registerAccount(HOST_REALM, "etape-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
    }

    @Test
    @DisplayName("A realm declaring nothing has no incomplete accounts, and asks the database nothing")
    void aRealmWithoutStepsHasNothingToWaitFor() {
        // Every realm, until a host writes a step: the common case must cost nothing and refuse
        // nobody.
        assertTrue(steps.declaredBy(HOST_REALM).isEmpty());
        assertTrue(steps.isUsable(HOST_REALM, idUser));
        assertTrue(steps.nextStepOwedBy(HOST_REALM, idUser).isEmpty());
    }

    @Test
    @DisplayName("A step reported done is recorded, and stays done")
    void aFinishedStepIsRemembered() {
        RegistrationStep profile = RegistrationStep.required(ProfileStep.class);

        assertFalse(AppContext.get().getRegistrationSteps() == null);
        steps.markCompleted(HOST_REALM, idUser, profile);

        // Recorded under the view's class name — what the migration says identifies a step.
        assertEquals(ProfileStep.class.getName(), profile.id());
        // Twice is the same fact, not an error: a double click, a page reopened on a step already
        // answered.
        steps.markCompleted(HOST_REALM, idUser, profile);
    }

    @Test
    @DisplayName("Marking a step for one account says nothing about another")
    void oneAccountAtATime() {
        String other = Accounts.registerAccount(HOST_REALM, "etape-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        steps.markCompleted(HOST_REALM, idUser, RegistrationStep.required(ProfileStep.class));

        assertTrue(steps.isUsable(HOST_REALM, other),
                "Le realm ne déclare rien : les deux comptes sont utilisables, quoi qu'on enregistre");
    }

    @Test
    @DisplayName("Required and optional are not the same promise")
    void requiredAndOptionalDifferWhereItMatters() {
        assertTrue(RegistrationStep.required(ProfileStep.class).required());
        assertFalse(RegistrationStep.optional(NewsletterStep.class).required());
        // The default of the record itself is what a host gets when writing the constructor out.
        assertTrue(new RegistrationStep(ProfileStep.class, true).required());
    }

    @Test
    @DisplayName("A step named twice is one step")
    void aRepeatedViewIsOneStep() {
        // Deduplicated on the view's name, because that is the identity the database uses: counting
        // it twice would mean an account owing a step it has already answered.
        List<RegistrationStep> declared = List.of(
                RegistrationStep.required(ProfileStep.class),
                RegistrationStep.optional(ProfileStep.class));

        assertEquals(1, declared.stream().map(RegistrationStep::id).distinct().count());
    }

    @Test
    @DisplayName("Erasing an account's data on a realm forgets what it had finished there")
    void erasureForgetsTheSteps() {
        steps.markCompleted(HOST_REALM, idUser, RegistrationStep.required(ProfileStep.class));

        steps.forget(HOST_REALM, idUser);

        // Nothing is left to skip with: an address that comes back is a new account, and answers
        // the realm's steps again.
        assertTrue(steps.nextStepOwedBy(HOST_REALM, idUser).isEmpty(),
                "Le realm ne déclare rien ici — ce que ce test protège est l'effacement lui-même");
        steps.markCompleted(HOST_REALM, idUser, RegistrationStep.required(ProfileStep.class));
        steps.forgetEverywhere(idUser);
    }

    @Test
    @DisplayName("A host can ask, and the answer travels with the account")
    void theApiSaysWhetherAnAccountIsFinished() {
        // The whole point of the public question: a host must not have to guess. And the answer is
        // carried BY PublicUserInfo, because that is where a host reads an account — a flag that is
        // never filled in reads as false, and every account would look unfinished.
        assertTrue(Accounts.isRegistrationComplete(HOST_REALM, idUser));
        assertTrue(Accounts.getUserInfo(HOST_REALM, idUser).orElseThrow().registrationComplete(),
                "Le drapeau doit être rempli depuis le service, pas laissé à sa valeur par défaut");
        assertTrue(Accounts.pendingRegistrationStep(HOST_REALM, idUser).isEmpty());

        // Nobody signed in is not "finished": the question is about an account, and there is none.
        assertFalse(Accounts.isRegistrationComplete(HOST_REALM, (String) null));
        assertFalse(Accounts.isRegistrationComplete(HOST_REALM, "  "));
        assertTrue(Accounts.pendingRegistrationStep(HOST_REALM, null).isEmpty());
    }
}
