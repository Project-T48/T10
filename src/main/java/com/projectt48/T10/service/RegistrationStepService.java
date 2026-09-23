package com.projectt48.T10.service;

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
 */
public class RegistrationStepService {

    private final RegistrationStepDataBase repository;

    public RegistrationStepService(AccountDbManager dbManager) {
        this.repository = new RegistrationStepDataBase(dbManager);
    }

    /**
     * What this realm declares, in the order it declared them; empty for a realm declaring none.
     */
    public List<RegistrationStep> declaredBy(String realmId) {
        AppConfig config = AppContext.get().getConfig(realmId);
        return declaredBy(config.getRealmClass());
    }

    /** Same, from the realm class itself — the form the filters use, which have it in hand. */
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

    /** Whether this account may be used on this realm — the one question the filters ask. */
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
        LogAPI.config("RegistrationStepService", "[T10] Étape d'inscription " + step.id()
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
