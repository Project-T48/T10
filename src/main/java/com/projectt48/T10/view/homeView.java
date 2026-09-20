package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.io.InputStream;
import java.util.Properties;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

/**
 * Main T10 account/system view.
 */
@Route("homeAccount")
@AccountRealm(access = PUBLIC, bindsRealm = false)
public class homeView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private boolean darkTheme;
    private AppConfig config;
    private String version;
    private VaadinSession vaadinSession;

    public homeView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    private void content() {

        Rules rules = new Rules();
        CardContainer cardContainer = new CardContainer();

        cardContainer.createCardParticularDev(rules.createTitle("T10"));

        rules.createRuleCenter(cardContainer);
        rules.createRuleGuideLine();

        cardContainer = new CardContainer();
        cardContainer.createCard95(
                rules.createRuleLabelLeft(Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), "T10SystemVersion", this.vaadinSession))
                , rules.createBoldSpan(version)
                , rules.createRuleLabelLeft(Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), "T10SystemApplication", this.vaadinSession))
                , rules.createBoldSpan(this.config.getAppName() + " (" + this.config.getRealmId() + ")")
        );
        rules.createRuleCenter(cardContainer);

        getContent().add(ViewHeaderFooter.mainContent(this.config, rules));
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        Properties props = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/app.properties")) {
            props.load(in);
            version = props.getProperty("app.version");
        } catch (Exception ignored) {
            version = "0.0.1";
        }
        this.vaadinSession = event.getUI().getSession();
        this.config = Realms.getCurrentRealmConfig(this.vaadinSession);
        this.darkTheme = Prefs.isDarkTheme(this.vaadinSession);
        T48Theme.apply(this.darkTheme);

        // Counted at the login and said once, on whichever T10 page is opened first (see Auth) —
        // this one is often it, being where a visitor lands with no host index route.
        int waiting = Auth.consumePendingAccountRequestsNotice(this.vaadinSession);
        if (waiting > 0) {
            new SnackBar(Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(),
                    "T10AccountRequestsWaitingNotice", this.vaadinSession) + " (" + waiting + ")",
                    SnackBar.Type.SUCCESS).show();
        }

        new PlayCircleAnimation(
                this,
                PlayCircleAnimation.getAnimationStyleByTheme(this.darkTheme),
                this::content
        );
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.config, "T10PageTitleHome", VaadinSession.getCurrent());
    }
}
