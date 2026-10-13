package com.projectt48.T10.view;

import com.projectt48.T10.api.Arrival;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Orders;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.PendingOrderType;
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
import com.projectt48.T10.view.part.OrderActions;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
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
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/**
 * The arrival (api.Arrival): what a login left to hand over or to ask, before the page it leads to.
 * First the rescue keys, stored only once their holder says they are noted; then an export or an
 * erasure ready, offered once; then the realm's registration steps (service.RegistrationStepService),
 * an optional one with a button to pass it; then the page asked for. On every screen a way out —
 * logging out — for somebody who will not go on: nothing is lost, the next login comes back here.
 */
@Route("completeAccount")
@AccountRealm(bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.USER)
public class CompleteAccountView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    /** What the arrival shows next. */
    private enum Phase { KEYS, ORDERS, STEPS, DONE }

    private AppConfig realmConfig;
    private String idUser;
    private Rules rule;
    /** Whether the panel is opening a step, which is when the host's initialise runs. */
    private boolean opening;
    private boolean rebuildAfterOpening;
    /** The keys to note, while the keys are what is shown. */
    private List<String> keysToNote = List.of();
    private String titleKey = "T10RegistrationStepTitle";
    /** Whether a step was answered or passed here, which the way out confirms. */
    private boolean stepAnswered;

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
        Phase phase = nextPhase();
        if (phase == Phase.DONE) {
            Arrival.done(this.realmConfig.getRealmId(), session);
            Location target = new Location(Realms.consumeReturnLocation(this.realmConfig.getRealmId(), session));
            if (target.getQueryParameters().getParameters().isEmpty()) {
                Forward.to(event, target.getPath());
            } else {
                event.forwardTo(target.getPath(), target.getQueryParameters());
            }
            return;
        }
        show(phase);
    }

    /** What comes next: the keys, then what is ready, then the steps — nothing once all is done. */
    private Phase nextPhase() {
        String realmId = this.realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();
        this.keysToNote = List.of();
        try {
            this.keysToNote = Orders.keysToNote(realmId, session);
        } catch (RuntimeException failure) {
            // The order stays: the next login offers a new set.
            LogAPI.warn("CompleteAccountView", "[T10] Rescue keys not prepared on " + realmId + ": " + failure.getMessage());
        }
        if (!this.keysToNote.isEmpty()) {
            return Phase.KEYS;
        }
        if (Orders.hasOffer(realmId, session)) {
            if (readyOrders().isEmpty()) {
                // The keys were all it held.
                Orders.takeOffer(realmId, session);
            } else {
                return Phase.ORDERS;
            }
        }
        if (AppContext.get().getRegistrationStepService().nextStepOwedBy(realmId, this.idUser).isPresent()) {
            return Phase.STEPS;
        }
        return Phase.DONE;
    }

    /** The export and erasures this connection may carry out. */
    private List<PendingOrderType> readyOrders() {
        return Stream.of(PendingOrderType.exportData, PendingOrderType.eraseAccount, PendingOrderType.eraseIdentity)
                .filter(type -> Orders.isReady(this.realmConfig.getRealmId(), type, VaadinSession.getCurrent()))
                .toList();
    }

    private void showNext() {
        show(nextPhase());
    }

    private void show(Phase phase) {
        switch (phase) {
            case KEYS -> showKeys();
            case ORDERS -> showOrders();
            case STEPS -> showNextStep();
            case DONE -> leaveForApplication();
        }
    }

    /** The rescue keys, stored only once their holder says they are noted. */
    private void showKeys() {
        this.titleKey = "T10ArrivalTitle";
        String realmId = this.realmConfig.getRealmId();
        Rules screen = newScreen();
        explain(screen, "T10KeysToNote");
        screen.add(new DisplaySecureKey(realmId, this.keysToNote, null));
        Button noted = new Button(translate("T10KeysNotedButton"));
        noted.addClickListener(e -> {
            if (Orders.keysNoted(realmId, VaadinSession.getCurrent())) {
                new SnackBar(translate("T10KeysNotedDone"), SnackBar.Type.SUCCESS).show();
            } else {
                new SnackBar(translate("T10KeysNotStored"), SnackBar.Type.ERROR).show();
            }
            showNext();
        });
        screen.add(new FormComponent()
                .add(new ButtonRow(buttonGreen, noted))
                .add(new ButtonRow(buttonGrey, logoutButton())));
        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, screen));
    }

    /** An export or an erasure ready: offered once here, and still in Mon compte afterwards. */
    private void showOrders() {
        this.titleKey = "T10ArrivalTitle";
        String realmId = this.realmConfig.getRealmId();
        Rules screen = newScreen();
        for (PendingOrderType type : readyOrders()) {
            explain(screen, switch (type) {
                case exportData -> "T10OrderExportData";
                case eraseIdentity -> "T10OrderEraseIdentity";
                default -> "T10OrderEraseAccount";
            });
            screen.add(type == PendingOrderType.exportData
                    ? OrderActions.export(realmId, () -> { })
                    : OrderActions.confirmErasure(realmId, type));
        }
        explain(screen, "T10OrderReadyLater");
        Button carryOn = new Button(translate("T10ArrivalContinue"));
        carryOn.addClickListener(e -> {
            Orders.takeOffer(realmId, VaadinSession.getCurrent());
            showNext();
        });
        screen.add(new FormComponent()
                .add(new ButtonRow(buttonGreen, carryOn))
                .add(new ButtonRow(buttonGrey, logoutButton())));
        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, screen));
    }

    /** An empty screen under the arrival's title. */
    private Rules newScreen() {
        getContent().removeAll();
        showTitle();
        Rules screen = new Rules();
        CardContainer title = new CardContainer();
        title.createCardParticularDev(screen.createTitle(translate(this.titleKey)));
        screen.createRuleCenter(title);
        return screen;
    }

    /** A sentence of the arrival, in a card like the rest of the screen. */
    private void explain(Rules screen, String key) {
        CardContainer card = new CardContainer();
        card.createCard95(screen.createRuleLabelLeft(translate(key)));
        screen.createRuleCenter(card);
    }

    /** The tab's title follows the phase: the page is rebuilt, not navigated to again. */
    private void showTitle() {
        UI.getCurrent().getPage().setTitle(getPageTitle());
    }

    /**
     * The realm's steps, as the sequence they are — a panel showing how many there are and where
     * one stands, rather than one form after another with no horizon.
     */
    private void showNextStep() {
        this.titleKey = "T10RegistrationStepTitle";
        getContent().removeAll();
        showTitle();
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
                this.stepAnswered = true;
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
            this.stepAnswered = true;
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

    /** Everything handed over and answered: on to the page the login was leading to. */
    private void leaveForApplication() {
        String realmId = this.realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();
        if (this.stepAnswered) {
            new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
        }
        Arrival.done(realmId, session);
        // Split, like LoginView#proceedToApplication: the destination keeps its query string.
        Location target = new Location(Realms.consumeReturnLocation(realmId, session));
        UI.getCurrent().navigate(target.getPath(), target.getQueryParameters());
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, this.titleKey, VaadinSession.getCurrent());
    }
}
