package com.projectt48.T10.view;

import com.projectt48.T10.api.Roles;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.AdminPageDisplay;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.view.part.*;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.maincontent.MainContent;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.tablayout.TabLayout;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

/**
 * The shell both administration panels share — tabs, realm selector, theme, title — with each
 * subclass supplying only WHICH pages it shows.
 */
public abstract class AdminPanelBase extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    protected boolean darkTheme;
    protected AppConfig config;
    protected VaadinSession vaadinSession;

    private TabLayout tabLayout;
    /** The pages actually displayed, in tab order. */
    private List<AdminPageDisplay> pages = List.of();

    protected AdminPanelBase() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    /** Which panel this is — its pages, and the role its counterpart requires. */
    protected abstract Role panelRole();

    /** Translation key of the browser-tab title. */
    protected abstract String titleKey();

    /** Where the "go to the other panel" button leads, empty when there is no counterpart. */
    protected abstract Optional<Class<? extends Component>> counterpartView();

    /** Translation key of that button's label. */
    protected abstract String counterpartLabelKey();

    private void widget() {
        CardContainer card = new CardContainer();
        Rules rules = new Rules();
        card.createCardParticularDev(rules.createTitle(
                Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), "T10SystemApplication", this.vaadinSession)));
        rules.createRuleCenter(card);
        rules.createRuleGuideLine();

        counterpartButton().ifPresent(button -> {
            rules.createRuleCenter(button);
            rules.createRuleGuideLine();
        });

        this.pages = AdminPageDisplay.forRole(panelRole());
        tabLayout = new TabLayout(TabLayout.Orientation.VERTICAL, false); // cache=false partout
        for (AdminPageDisplay pageDisplay : this.pages) {
            tabLayout.addTab(
                    Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), pageDisplay.getValue(), this.vaadinSession),
                    null,
                    () -> buildPageContent(pageDisplay)   // Supplier
            );
        }

        rules.createRuleCenter(tabLayout);
        getContent().add(ViewHeaderFooter.mainContent(this.config,rules));
    }

    /**
     * The link to the other panel, shown only to an account that actually holds the other role — a
     * button leading to a route that would refuse the navigation is worse than no button.
     */
    private Optional<Button> counterpartButton() {
        Optional<Class<? extends Component>> target = counterpartView();
        Role otherRole = (panelRole() == Role.DEV) ? Role.ADMIN : Role.DEV;
        if (target.isEmpty() || !Roles.hasRoleOnAnyAuthenticatedRealm(this.vaadinSession, otherRole)) {
            return Optional.empty();
        }
        Button button = new Button(Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(),
                counterpartLabelKey(), this.vaadinSession));
        button.addClickListener(event -> UI.getCurrent().navigate(target.get()));
        return Optional.of(button);
    }

    /**
     * Construit le contenu d'un onglet : le sélecteur de realm (listRealm) s'affiche pour toutes
     * les pages SAUF dbConf, comme dans la version d'origine.
     */
    private Component buildPageContent(AdminPageDisplay pageDisplay) {
        Rules rule = new Rules();
        // Asked again at each tab: a role withdrawn on this realm since the panel opened must not
        // leave its screens acting on it.
        if (!managesRealm(this.config.getRealmId())) {
            UI.getCurrent().getPage().reload();
            return rule;
        }
        switch (pageDisplay) {
            case dashboard -> {
                listRealm(rule);
                rule.createRuleCenter(new AdminDashboard(this.config));
            }
            case realmConf -> {
                listRealm(rule);
                rule.createRuleCenter(new RealmConfig(this.config));
            }
            case passwordPolicy -> {
                listRealm(rule);
                rule.createRuleCenter(new PasswordPolicyConfig(this.config));
            }
            case dbConf -> rule.createRuleCenter(new DbConfig());
            case captchaConf -> {
                listRealm(rule);
                rule.createRuleCenter(new CaptchaConfig(this.config));
            }
            case oidcConf -> {
                listRealm(rule);
                rule.createRuleCenter(new OidcConnector(this.config, null, true, null));
            }
            case userManagement -> {
                listRealm(rule);
                rule.createRuleCenter(new UserManagement(this.config));
            }
            case auditLog -> {
                listRealm(rule);
                rule.createRuleCenter(new AuditLogViewer(this.config));
            }
            case securityMonitor -> {
                listRealm(rule);
                rule.createRuleCenter(new SecurityMonitor(this.config));
            }
            case docT10 -> rule.createRuleCenter(new Documentation(this.config));
            case dbTransfer -> rule.createRuleCenter(new DbTransfer(this.config));
        }

        return rule;
    }

    /** The realms this session may switch to: those this panel may act on (see managedRealms). */
    private void listRealm(Rules rule) {
        List<AppConfig> realmList = managedRealms();
        if (!realmList.isEmpty()) {
            Select<AppConfig> selectRealm = new Select<>();
            selectRealm.setItems(realmList);
            selectRealm.setItemLabelGenerator(AppConfig::getAppName);
            selectRealm.setValue(this.config);
            selectRealm.addValueChangeListener(e -> {
                if (e.isFromClient() && e.getValue() != null) {
                    switchRealm(e.getValue());
                }
            });

            String selectRealmLabel = Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), "T10SelectRealmLabel", this.vaadinSession);

            rule.createRuleGuideLine();
            rule.createRuleCenter(new CardContainer().createCard70(new SelectRow<>(selectRealmLabel, selectRealm, true)));
        }
    }

    /**
     * The realms this panel may act on: logged into, and holding this panel's role THERE, with the
     * account logged into that realm (Roles#authenticatedRealmsWithRole).
     */
    private List<AppConfig> managedRealms() {
        return Roles.authenticatedRealmsWithRole(this.vaadinSession, panelRole()).stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
    }

    private boolean managesRealm(String realmId) {
        return Roles.authenticatedRealmsWithRole(this.vaadinSession, panelRole()).contains(realmId);
    }

    private void switchRealm(AppConfig newConfig) {
        if (newConfig == null || newConfig.getRealmId().equals(this.config.getRealmId())
                || !managesRealm(newConfig.getRealmId())) {
            return;
        }
        this.config = newConfig;
        // Makes the picked realm survive a reload of this same route: @AccountRealm(bindsRealm =
        // false) means AccountSecurityFilter does not record the switch on its own
        Realms.setRequestedRealm(newConfig.getRealmId(), this.vaadinSession);

        // Re-read AFTER the line above, never before: the theme of a visitor who has not chosen one
        // is the new realm's own (AppConfig.withDarkTheme), and it is that call that makes the new
        // realm the one the session resolves to.
        this.darkTheme = Prefs.isDarkTheme(this.vaadinSession);
        T48Theme.apply(this.darkTheme);

        // Chaque onglet reconstruit son contenu tout seul via son Supplier au prochain clic
        int activeIndex = tabLayout.getActiveIndex();
        if (activeIndex >= 0 && activeIndex < this.pages.size()) {
            tabLayout.setTabContent(activeIndex, buildPageContent(this.pages.get(activeIndex)));
        }
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        this.vaadinSession = event.getUI().getSession();
        this.config = Realms.getCurrentRealmConfig(this.vaadinSession);

        // The realm the session was last on is a suggestion, not a permission.
        List<AppConfig> managed = managedRealms();
        if (managed.isEmpty()) {
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }
        if (managed.stream().noneMatch(realm -> realm.getRealmId().equals(this.config.getRealmId()))) {
            this.config = managed.getFirst();
            Realms.setRequestedRealm(this.config.getRealmId(), this.vaadinSession);
        }

        this.darkTheme = Prefs.isDarkTheme(this.vaadinSession);
        T48Theme.apply(this.darkTheme);

        new PlayCircleAnimation(
                this,
                PlayCircleAnimation.getAnimationStyleByTheme(this.darkTheme),
                this::widget
        );
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.config, titleKey(), VaadinSession.getCurrent());
    }
}
