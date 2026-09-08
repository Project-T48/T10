package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.AdminPageDisplay;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.view.part.*;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.tablayout.TabLayout;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.enums.RouteAccess.PRIVATE;

@Route("adminCenter")
@AccountRealm(access = PRIVATE, bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.ADMIN)
public class AdminCenter extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private boolean darkTheme;
    private AppConfig config;
    private VaadinSession vaadinSession;
    private TabLayout adminLayout;

    public AdminCenter() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    private void widget() {
        CardContainer card = new CardContainer();
        Rules rules = new Rules();
        card.createCardParticularDev(rules.createTitle(
                Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), "T10SystemApplication", this.vaadinSession)));
        rules.createRuleCenter(card);
        rules.createRuleGuideLine();

        adminLayout = new TabLayout(TabLayout.Orientation.VERTICAL, false); // cache=false partout
        for (AdminPageDisplay pageDisplay : AdminPageDisplay.values()) {
            adminLayout.addTab(
                    Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), pageDisplay.getValue(), this.vaadinSession),
                    null,
                    () -> buildPageContent(pageDisplay)   // Supplier — rappelé à chaque clic sur l'onglet
            );
        }

        rules.createRuleCenter(adminLayout);
        getContent().add(rules);
    }

    /**
     * Construit le contenu d'un onglet : le sélecteur de realm (listRealm)
     * s'affiche pour toutes les pages SAUF dbConf, comme dans la version d'origine.
     */
    private Component buildPageContent(AdminPageDisplay pageDisplay) {
        Rules rule = new Rules();
        switch (pageDisplay) {
            case dashboard -> {
                listRealm(rule);
                rule.createRuleCenter(new AdminDashboard(this.config));
            }
            case realmConf -> {
                listRealm(rule);
                rule.createRuleCenter(new RealmConfig(this.config));
                rule.createRuleGuideLine();
                // Below the realm's own settings rather than in a tab of its own: it is realm
                // configuration, and it reads against the same realm the selector above picked.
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

    /**
     * The realms this admin session may switch to: those it is authenticated on (see
     * Auth#getAuthenticatedRealms), resolved to their config via Realms#getRealmConfig. A realmId
     * the registry no longer knows (removed since login) simply drops out rather than failing the
     * whole list.
     */
    private void listRealm(Rules rule) {
        List<AppConfig> realmList = Auth.getAuthenticatedRealms(this.vaadinSession).stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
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

    private void switchRealm(AppConfig newConfig) {
        if (newConfig == null || newConfig.getRealmId().equals(this.config.getRealmId())) {
            return;
        }
        this.config = newConfig;
        // Makes the picked realm survive a reload of this same route: @AccountRealm(bindsRealm
        // = false) means AccountSecurityFilter does not record the switch on its own — deliberately,
        // since anyRealm = true must not force any one realm binding by itself. See
        // Realms#setRequestedRealm.
        Realms.setRequestedRealm(newConfig.getRealmId(), this.vaadinSession);

        // Re-read AFTER the line above, never before: the theme of a visitor who has not chosen
        // one is the new realm's own (AppConfig.withDarkTheme), and it is that call that makes the
        // new realm the one the session resolves to. Without this, switching realms rebuilt every
        // tab in the previous realm's theme until the next navigation. resumeAccount's own
        // switchRealm already did this — this screen was the one that forgot.
        this.darkTheme = Prefs.isDarkTheme(this.vaadinSession);
        T48Theme.apply(this.darkTheme);

        // Chaque onglet reconstruit son contenu tout seul via son Supplier au
        // prochain clic — sauf celui affiché maintenant, qui ne sera pas
        // re-sélectionné : on le force à jour immédiatement.
        int activeIndex = adminLayout.getActiveIndex();
        if (activeIndex >= 0) {
            adminLayout.setTabContent(activeIndex, buildPageContent(AdminPageDisplay.values()[activeIndex]));
        }
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        this.vaadinSession = event.getUI().getSession();
        this.config = Realms.getCurrentRealmConfig(this.vaadinSession);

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
        return ViewTitle.of(this.config, "T10PageTitleAdmin", VaadinSession.getCurrent());
    }
}
