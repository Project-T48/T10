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
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.dynamicpanel.DynamicPanel;
import com.projectt48.vaadinUi.vaadinComposant.dynamicpanel.StepBreadcrumb;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;

/**
 * Where an account finishes what its realm asks of it — the third stage of a registration (see
 * Service.RegistrationSteps).
 * <p>
 * Every other private page of that realm sends the visitor here while a required step is owed, so
 * this is the one page that must not: the filter lets it through by name. It shows the steps one
 * after another, in the order the realm declared them, and each one ends when it says so.
 * <p>
 * <b>There is a way out.</b> A logout button, and it is deliberate: somebody who will not give what
 * is being asked must be able to leave. Without it, refusing a field would mean a page with no exit
 * — the account is unusable either way, but being stuck on a screen is not the same thing as
 * choosing not to finish.
 * <p>
 * A step whose view cannot be built, or does not implement {@link RegistrationStepView}, is the
 * host's mistake and T10 says so rather than silently letting the account through: the realm
 * declared that this was required.
 */
@Route("completeAccount")
@AccountRealm(bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.USER)
public class completeAccountView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private AppConfig realmConfig;
    private String idUser;
    private Rules rule;

    public completeAccountView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();
        this.realmConfig = Realms.getCurrentRealmConfig(session);
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), session)) {
            Forward.to(event, loginView.class);
            return;
        }
        this.idUser = Accounts.getCurrentUser(this.realmConfig.getRealmId(), session)
                .map(PublicUserInfo::idUser)
                .orElse(null);
        T48Theme.apply(Prefs.isDarkTheme(session));

        // Nothing owed: this page has no reason to exist for this account, and landing on it by
        // typing its address should not look like an error.
        if (AppContext.get().getRegistrationSteps().nextStepOwedBy(this.realmConfig.getRealmId(), this.idUser).isEmpty()) {
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }
        showNextStep();
    }

    /**
     * The realm's steps, as the sequence they are — a panel showing how many there are and where
     * one stands, rather than one form after another with no horizon.
     * <p>
     * <b>The caption says whose forms these are.</b> What is shown inside a step is written by the
     * application, not by T10: its fields, its wording, its rules. Somebody filling it should know
     * that, so they know who to ask when a field makes no sense — and so that T10 is not blamed for
     * a question it never wrote, nor credited with one it cannot vouch for.
     */
    private void showNextStep() {
        getContent().removeAll();
        this.rule = new Rules();

        List<RegistrationStep> declared = AppContext.get().getRegistrationSteps()
                .declaredBy(this.realmConfig.getRealmId());
        Optional<RegistrationStep> owed = AppContext.get().getRegistrationSteps()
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
        DynamicPanel panel = new DynamicPanel(breadcrumb);
        // Built once and kept: the host's form is the host's, and rebuilding it under somebody
        // filling it in would empty it. What renews a step is this method running again, which is
        // what happens when one has just been answered.
        for (RegistrationStep step : declared) {
            panel.addView(labelOf(step), FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "list-check"),
                    true, () -> build(step, panel));
        }
        // Only what is owed may be opened: a step already answered is not a page to go back to, and
        // one further along has not been reached.
        int current = declared.indexOf(owed.get());
        panel.setNavigationGuard((from, to) -> to == currentIndexOwed(declared));
        panel.forceNavigate(Math.max(current, 0));

        rule.add(panel);
        rule.add(new FormComposant().add(new ButtonRow(buttonGrey, logoutButton(), false)));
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
        return AppContext.get().getRegistrationSteps()
                .nextStepOwedBy(this.realmConfig.getRealmId(), this.idUser)
                .map(declared::indexOf)
                .orElse(-1);
    }

    /** A step's name in the breadcrumb: the view's simple name, which is the host's own word. */
    private String labelOf(RegistrationStep step) {
        return step.view().getSimpleName();
    }

    /**
     * Builds the step's view and hands it the account.
     * <p>
     * The callback marks the step done and moves on — so a step that never calls it is a step never
     * finished, which for a required one means an account that stays unusable. That is the contract
     * {@link RegistrationStepView} states, and it is the host's to honour.
     */
    private Component build(RegistrationStep step, DynamicPanel panel) {
        try {
            Component view = step.view().getDeclaredConstructor().newInstance();
            if (!(view instanceof RegistrationStepView stepView)) {
                LogAPI.error("completeAccountView", "[T10] L'étape " + step.id() + " du realm "
                        + this.realmConfig.getRealmId() + " n'implémente pas RegistrationStepView.", null);
                return brokenStep();
            }
            stepView.initialise(account(), () -> {
                AppContext.get().getRegistrationSteps()
                        .markCompleted(this.realmConfig.getRealmId(), this.idUser, step);
                // Rebuilt rather than navigated: what is owed has just changed, so the guard, the
                // breadcrumb and the captions all have a new answer to give.
                showNextStep();
            });
            return view;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LogAPI.error("completeAccountView", "[T10] Étape " + step.id() + " du realm "
                    + this.realmConfig.getRealmId() + " impossible à construire.", failure);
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

    /** The way out for somebody who will not answer — see the class javadoc. */
    private Button logoutButton() {
        Button leave = new Button(translate("T10RegistrationStepLeave"));
        leave.addClickListener(e -> {
            Auth.logout(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
            String landing = Realms.defaultLandingPath();
            UI.getCurrent().getPage().setLocation(landing.isEmpty() ? "./" : landing);
        });
        return leave;
    }

    private void leaveForApplication() {
        new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
        String landing = Realms.defaultLandingPath();
        UI.getCurrent().getPage().setLocation(landing.isEmpty() ? "./" : landing);
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, translate("T10RegistrationStepTitle"), VaadinSession.getCurrent());
    }
}
