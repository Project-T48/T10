package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.RegistrationStepDataBase;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.records.RegistrationStep;

import java.util.ArrayList;
import java.util.List;

/**
 * Whether an account has finished what its realm asks of it — the third stage of a registration
 * (see {@link com.projectt48.T10.interfaces.RegistrationStepsSupport}, what a realm declares).
 * <p>
 * <b>Complete, or not usable.</b> An account owing a required step reaches nothing private on that
 * realm: not a page, not a servlet, not an endpoint answering a token. Anything less would make the
 * guarantee a suggestion, and a suggestion is what let incomplete accounts exist in the first place
 * — the step was offered by one screen, and the three other ways an account comes into being never
 * passed by it.
 * <p>
 * <b>What it costs to ask.</b> What a realm declares is a constant it returns from its own singleton
 * (Definitions), so asking costs a method call and no allocation. What an account has finished is
 * read from the database, and only for a realm that declares something — a realm with no step never
 * causes a query, which is every realm until a host writes one.
 */
public class RegistrationSteps {

    private final RegistrationStepDataBase repository;

    public RegistrationSteps(AccountDbManager dbManager) {
        this.repository = new RegistrationStepDataBase(dbManager);
    }

    /** What this realm declares, in the order it declared them; empty for a realm declaring none. */
    public List<RegistrationStep> declaredBy(String realmId) {
        AppConfig config = AppContext.get().getConfig(realmId);
        return declaredBy(config.getRealmClass());
    }

    /**
     * Same, from the realm class itself — the form the filters use, which have it in hand.
     * <p>
     * {@code Definitions.of} hands back the realm's own singleton, so this is a method call on an
     * object that already exists, returning a constant. A view named twice is one step: it is the
     * same question, and its name is what identifies it in the database.
     */
    public List<RegistrationStep> declaredBy(Class<? extends FullRealmDefinition> realmClass) {
        if (realmClass == null) {
            return List.of();
        }
        List<RegistrationStep> declared = Definitions.of(realmClass).registrationSteps();
        if (declared == null || declared.isEmpty()) {
            return List.of();
        }
        List<RegistrationStep> steps = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (RegistrationStep step : declared) {
            if (step != null && !seen.contains(step.id())) {
                seen.add(step.id());
                steps.add(step);
            }
        }
        return List.copyOf(steps);
    }

    /**
     * The next step this account owes on this realm, or empty when it owes none — what a filter
     * asks before letting a request through, and what the completion view shows.
     * <p>
     * Optional steps are offered once, in their declared order, and then never again: they are
     * counted as finished the moment they have been shown and left. Required ones are owed until
     * they report done.
     */
    public java.util.Optional<RegistrationStep> nextStepOwedBy(String realmId, String idUser) {
        List<RegistrationStep> declared = declaredBy(realmId);
        if (declared.isEmpty()) {
            return java.util.Optional.empty();
        }
        List<String> done = repository.findCompleted(realmId, idUser);
        return declared.stream()
                .filter(step -> !done.contains(step.id()))
                .findFirst();
    }

    /**
     * Whether this account may be used on this realm — the one question the filters ask.
     * <p>
     * Only a <b>required</b> step makes an account unusable. An optional one left unanswered is a
     * step somebody declined, which is what declaring it optional means.
     */
    public boolean isUsable(String realmId, String idUser) {
        List<RegistrationStep> declared = declaredBy(realmId);
        if (declared.isEmpty()) {
            return true;
        }
        List<String> done = repository.findCompleted(realmId, idUser);
        return declared.stream()
                .filter(RegistrationStep::required)
                .allMatch(step -> done.contains(step.id()));
    }

    /** Records a step as finished — called when its view reports done, and by nothing else. */
    public void markCompleted(String realmId, String idUser, RegistrationStep step) {
        repository.markCompleted(realmId, idUser, step.id(), System.currentTimeMillis());
        LogAPI.config("RegistrationSteps", "[T10] Étape d'inscription " + step.id()
                + " terminée sur " + realmId + " pour l'identité " + idUser + ".");
    }

    /** Forgets this account's record on one realm — see Rgpd. */
    public void forget(String realmId, String idUser) {
        repository.deleteForAccount(realmId, idUser);
    }

    /** Forgets it on every realm — a global erasure. */
    public void forgetEverywhere(String idUser) {
        repository.deleteForIdentity(idUser);
    }
}
