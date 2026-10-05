package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.RegistrationStepView;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.components.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.components.dynamicpanel.DynamicPanel;
import com.projectt48.vaadinUi.components.dynamicpanel.PanelStep;
import com.projectt48.vaadinUi.components.dynamicpanel.StepBreadcrumb;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/**
 * Where an account finishes what its realm asks of it — the third stage of a registration (see
 * service.RegistrationStepService): the realm's steps one after another, an optional one with a
 * button to pass it, and on every screen a way out — logging out — for somebody who will not answer
 * a required step: the account then stays unusable, which is not the same as being stuck here.
 */
@Route("completeAccount")
@AccountRealm(bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.USER)
public class CompleteAccountView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private AppConfig realmConfig;
    private String idUser;
    private Rules rule;
    /** Whether the panel is opening a step, which is when the host's initialise runs. */
    private boolean opening;
    private boolean rebuildAfterOpening;

    public CompleteAccountView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();
        this.realmConfig = Realms.getCurrentRealmConfig(session);
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), session)) {
            Forward.to(event, LoginView.class);
            return;
        }
        this.idUser = Accounts.getCurrentUser(this.realmConfig.getRealmId(), session)
                .map(PublicUserInfo::idUser)
                .orElse(null);
        T48Theme.apply(Prefs.isDarkTheme(session));

        // Nothing owed: this page has no reason to exist for this account, and landing on it by
        // typing its address should not look like an error.
        if (AppContext.get().getRegistrationStepService().nextStepOwedBy(this.realmConfig.getRealmId(), this.idUser).isEmpty()) {
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }
        showNextStep();
    }

    /**
     * The realm's steps, as the sequence they are — a panel showing how many there are and where
     * one stands, rather than one form after another with no horizon.
     */
    private void showNextStep() {
        getContent().removeAll();
        this.rule = new Rules();

        List<RegistrationStep> declared = AppContext.get().getRegistrationStepService()
                .declaredBy(this.realmConfig.getRealmId());
        Optional<RegistrationStep> owed = AppContext.get().getRegistrationStepService()
                .nextStepOwedBy(this.realmConfig.getRealmId(), this.idUser);
        if (owed.isEmpty() || declared.isEmpty()) {
            leaveForApplication();
            return;
        }

        CardContainer title = new CardContainer();
        title.createCardParticularDev(rule.createTitle(translate("T10RegistrationStepTitle")));
        rule.createRuleCenter(title);

        StepBreadcrumb breadcrumb = StepBreadcrumb.builder()
                .progressBar(true)
                .stepNumbers(true)
                .captionProvider(index -> captionFor(declared, index))
                .build();
        DynamicPanel<PanelStep> panel = DynamicPanel.of(breadcrumb);
        // Built once and kept: the host's form is the host's, and rebuilding it under somebody
        // filling it in would empty it.
        for (RegistrationStep step : declared) {
            panel.add(PanelStep.lazy(labelOf(step), FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "list-check"),
                    () -> build(step, panel)).cache(true));
        }
        // Only what is owed may be opened: a step already answered is not a page to go back to, and
        // one further along has not been reached.
        int current = declared.indexOf(owed.get());
        panel.setNavigationGuard((from, to) -> to == currentIndexOwed(declared));
        // The panel builds the step's view as it opens it, and the host's initialise runs in there.
        this.opening = true;
        try {
            panel.forceNavigate(Math.max(current, 0));
        } finally {
            this.opening = false;
        }
        if (this.rebuildAfterOpening) {
            // A step reported done from inside its own initialise: what is owed has changed under
            // the panel being built, so this one is dropped for a new one rather than patched.
            this.rebuildAfterOpening = false;
            showNextStep();
            return;
        }

        FormComponent actions = new FormComponent();
        // An optional step is offered, not imposed: the way past it is as visible as the form.
        if (!owed.get().required()) {
            actions.add(new ButtonRow(buttonGrey, skipButton(owed.get())));
        }
        actions.add(new ButtonRow(buttonGrey, logoutButton()));
        rule.add(panel);
        rule.add(actions);
        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, rule));
    }

    /** The caption under the breadcrumb: whose form this is, and whether it may be skipped. */
    private String captionFor(List<RegistrationStep> declared, int index) {
        String whose = translate("T10RegistrationStepHostOwned");
        if (index < 0 || index >= declared.size()) {
            return whose;
        }
        return whose + " " + translate(declared.get(index).required()
                ? "T10RegistrationStepRequired" : "T10RegistrationStepOptional");
    }

    /** Which step is owed right now, by index — what the guard allows and nothing else. */
    private int currentIndexOwed(List<RegistrationStep> declared) {
        return AppContext.get().getRegistrationStepService()
                .nextStepOwedBy(this.realmConfig.getRealmId(), this.idUser)
                .map(declared::indexOf)
                .orElse(-1);
    }

    /**
     * A step's name in the breadcrumb: the host's own translation when it named the step, in the
     * visitor's language; the view's simple name when it did not.
     */
    private String labelOf(RegistrationStep step) {
        if (!step.hasTitle()) {
            return step.view().getSimpleName();
        }
        return Prefs.translate(this.realmConfig.getRealmId(), step.bundle(), step.titleKey(), VaadinSession.getCurrent());
    }

    /** Builds the step's view and hands it the account. */
    private Component build(RegistrationStep step, DynamicPanel<PanelStep> panel) {
        try {
            Component view = step.view().getDeclaredConstructor().newInstance();
            if (!(view instanceof RegistrationStepView stepView)) {
                LogAPI.error("CompleteAccountView", "[T10] The step " + step.id() + " of the realm "
                        + this.realmConfig.getRealmId() + " does not implement RegistrationStepView.", null);
                return brokenStep();
            }
            stepView.initialise(account(), () -> {
                AppContext.get().getRegistrationStepService()
                        .markCompleted(this.realmConfig.getRealmId(), this.idUser, step);
                if (this.opening) {
                    // Called from initialise itself: the page cannot be rebuilt while its panel is
                    // still opening this very view. showNextStep does it once the panel is done.
                    this.rebuildAfterOpening = true;
                    return;
                }
                // Rebuilt rather than navigated: what is owed has just changed, so the guard, the
                // breadcrumb and the captions all have a new answer to give.
                showNextStep();
            });
            return view;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LogAPI.error("CompleteAccountView", "[T10] Step " + step.id() + " of the realm "
                    + this.realmConfig.getRealmId() + " cannot be built.", failure);
            return brokenStep();
        }
    }

    /** Shown in place of a step the host's own code could not produce. */
    private Component brokenStep() {
        return new Rules().createRuleLabelLeft(translate("T10RegistrationStepBroken"));
    }

    private NewAccount account() {
        String realmId = this.realmConfig.getRealmId();
        return new NewAccount(realmId, this.idUser,
                AppContext.get().getUserService().email(this.idUser),
                Accounts.getUsername(realmId, this.idUser));
    }

    /** Past an optional step, which is then recorded as answered and not offered again. */
    private Button skipButton(RegistrationStep step) {
        Button skip = new Button(translate("T10RegistrationStepSkip"));
        skip.addClickListener(e -> {
            AppContext.get().getRegistrationStepService().skip(this.realmConfig.getRealmId(), this.idUser, step);
            showNextStep();
        });
        return skip;
    }

    /** The way out for somebody who will not answer — see the class javadoc. */
    private Button logoutButton() {
        Button leave = new Button(translate("T10RegistrationStepLeave"));
        leave.addClickListener(e -> {
            Auth.logout(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
            Landing.go();
        });
        return leave;
    }

    private void leaveForApplication() {
        new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
        Landing.goAfterSnackbar();
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, "T10RegistrationStepTitle", VaadinSession.getCurrent());
    }
}
