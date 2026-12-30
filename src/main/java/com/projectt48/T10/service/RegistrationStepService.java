package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RegistrationStepDataBase;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.internal.T10Step;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.spi.FrontEnd;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.records.RegistrationStep;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Whether an account has finished what its realm asks of it — the third stage of a registration
 * (see {@link com.projectt48.T10.interfaces.RegistrationStepsSupport}, what a realm declares).
 */
public class RegistrationStepService {

    private final RegistrationStepDataBase repository;

    public RegistrationStepService(DbManager dbManager) {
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
     * What this account is asked on this realm, in order: T10's own steps first (T10Step) — to the
     * installation's administrator, while they apply: a real address for the derived one, a second
     * factor — then what the realm declares. T10's are optional: they never make an account unusable.
     */
    public List<RegistrationStep> stepsFor(String realmId, String idUser) {
        List<RegistrationStep> t10Steps = t10StepsFor(realmId, idUser);
        if (t10Steps.isEmpty()) {
            return declaredBy(realmId);
        }
        List<RegistrationStep> steps = new ArrayList<>(t10Steps);
        steps.addAll(declaredBy(realmId));
        return List.copyOf(steps);
    }

    /** Whether this step is one of T10's own (T10Step), not one a realm declares. */
    public static boolean isT10Step(RegistrationStep step) {
        return Extensions.frontEnd()
                .filter(frontEnd -> Arrays.stream(T10Step.values())
                        .anyMatch(t10Step -> frontEnd.stepView(t10Step).filter(step.view()::equals).isPresent()))
                .isPresent();
    }

    private static List<RegistrationStep> t10StepsFor(String realmId, String idUser) {
        // What is in memory first: this is asked on every navigation.
        Optional<FrontEnd> frontEnd = Extensions.frontEnd();
        if (frontEnd.isEmpty() || !AdminAccountBootstrap.isEnabled()
                || !AdminAccountBootstrap.isBootstrapAdmin(realmId, idUser)) {
            return List.of();
        }
        List<RegistrationStep> steps = new ArrayList<>();
        for (T10Step step : T10Step.values()) {
            boolean applies = switch (step) {
                case ADMIN_EMAIL -> AdminAccountBootstrap.mayReplaceEmail(realmId, idUser);
                case ADMIN_OTP -> !AppContext.get().getUserService().isUseOtp(realmId, idUser);
            };
            if (applies) {
                frontEnd.get().stepView(step).ifPresent(view -> steps.add(
                        RegistrationStep.optional(view).titled(I18nName.account.getValue(), step.titleKey())));
            }
        }
        return steps;
    }

    /**
     * The next step this account owes on this realm, or empty when it owes none — what a filter
     * asks before letting a request through, and what the completion view shows.
     */
    public java.util.Optional<RegistrationStep> nextStepOwedBy(String realmId, String idUser) {
        List<RegistrationStep> declared = stepsFor(realmId, idUser);
        if (declared.isEmpty()) {
            return java.util.Optional.empty();
        }
        List<String> done = repository.findCompleted(realmId, idUser);
        return declared.stream()
                .filter(step -> !done.contains(step.id()))
                .findFirst();
    }

    /**
     * Whether this account may be used on this realm — what the servlet and token checks ask, and
     * which only a required step can refuse.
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

    /**
     * Whether any step, optional ones included, is still unanswered — what sends somebody to the
     * completion screen. An account may be usable and still have something to be offered.
     */
    public boolean hasUnansweredStep(String realmId, String idUser) {
        return nextStepOwedBy(realmId, idUser).isPresent();
    }

    /** Records a step as finished — called when its view reports done. */
    public void markCompleted(String realmId, String idUser, RegistrationStep step) {
        repository.markCompleted(realmId, idUser, step.id(), System.currentTimeMillis());
        LogAPI.configFor("T10", "RegistrationStepService", "[T10] Registration step " + step.id()
                + " completed on " + realmId + " for identity " + idUser + ".");
    }

    /**
     * Answers an optional step by not answering it: it is recorded as done, so that it is offered
     * once and never again.
     *
     * @throws IllegalArgumentException for a required step — the account is unusable until it is done
     */
    public void skip(String realmId, String idUser, RegistrationStep step) {
        if (step.required()) {
            throw new IllegalArgumentException("[T10] The step " + step.id() + " is required: it cannot be skipped.");
        }
        repository.markCompleted(realmId, idUser, step.id(), System.currentTimeMillis());
        LogAPI.configFor("T10", "RegistrationStepService", "[T10] Registration step " + step.id()
                + " skipped on " + realmId + " for identity " + idUser + ".");
    }

    /**
     * Records one step as done somewhere else than in its view — an account created by the host's
     * own code, or one that existed before the step was declared.
     *
     * @throws IllegalArgumentException if the realm does not declare that view: a step no one will ever ask is a mistake
     */
    public void markDoneElsewhere(String realmId, String idUser, Class<?> view) {
        String id = view == null ? null : view.getName();
        RegistrationStep step = declaredBy(realmId).stream()
                .filter(declared -> declared.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("[T10] " + id
                        + " is not a registration step of the realm " + realmId + "."));
        repository.markCompleted(realmId, idUser, step.id(), System.currentTimeMillis());
        LogAPI.configFor("T10", "RegistrationStepService", "[T10] Registration step " + step.id()
                + " declared done elsewhere on " + realmId + " for identity " + idUser + ".");
    }

    /**
     * Records every step the realm declares as done elsewhere, required and optional.
     *
     * @return how many steps this changed — zero for an account that owed nothing
     */
    public int markAllDoneElsewhere(String realmId, String idUser) {
        List<String> done = repository.findCompleted(realmId, idUser);
        int recorded = 0;
        for (RegistrationStep step : declaredBy(realmId)) {
            if (!done.contains(step.id())) {
                repository.markCompleted(realmId, idUser, step.id(), System.currentTimeMillis());
                recorded++;
            }
        }
        if (recorded > 0) {
            LogAPI.configFor("T10", "RegistrationStepService", "[T10] " + recorded + " registration step(s) declared done elsewhere on "
                    + realmId + " for identity " + idUser + ".");
        }
        return recorded;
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
