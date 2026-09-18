package com.projectt48.T10.view;

import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.StartupGate;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.maincontent.MainContent;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

/**
 * Shown to a visitor who arrived while T10 was still starting and whose wait ran out
 * (see {@link StartupGate}).
 * <p>
 * It exists so that the answer to "the server responded oddly during a restart" is a page that
 * says what is happening, rather than an IllegalStateException stack trace — which is what
 * arriving too early used to produce.
 * <p>
 * <b>Rarely seen, by design.</b> AccountSecurityFilter waits on the gate before forwarding here, so
 * an ordinary startup — seconds — simply makes the request pause and then succeed. This page is the
 * fallback for a startup slow enough to exhaust that wait, not the normal path.
 * <p>
 * <b>Deliberately not translated.</b> Resolving a locale needs a realm, and a realm is precisely
 * what is not available yet: any {@code translate()} call from here would fail the same way the
 * page exists to prevent. The text is therefore hardcoded, in the two languages most likely to be
 * understood by whoever is watching a server come up.
 */
@Route("t10-starting")
// Static: this view exists precisely because no realm is resolved yet, so there is nothing to
// name it with beyond the product itself.
@PageTitle(ViewTitle.FALLBACK)
@AccountRealm(access = PUBLIC, bindsRealm = false)
public class StartupView extends Composite<VerticalLayout> implements BeforeEnterObserver {

    /** Long enough not to hammer a server that is busy starting, short enough to feel alive. */
    private static final int RELOAD_AFTER_SECONDS = 5;

    public StartupView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
    }

    /**
     * Leaves as soon as T10 is up, and only builds the waiting screen otherwise.
     * <p>
     * This is what ends the reload cycle: each reload re-enters here, and the first one that finds
     * the gate open leaves for the ordinary landing route instead of scheduling another. It is also
     * what makes the page safe to open by hand — before, reaching it on a healthy server started a
     * reload loop nothing could stop, since nothing ever re-checked the state it was waiting on.
     */
    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        if (StartupGate.isReady()) {
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }
        buildWaitingScreen();
    }

    private void buildWaitingScreen() {
        getContent().removeAll();

        Rules rules = new Rules();
        CardContainer card = new CardContainer();
        card.createCardParticularDev(rules.createTitle("Démarrage en cours / Starting up"));
        rules.createRuleCenter(card);

        rules.createRuleCenter(rules.createRuleLabelLeft(
                "Le service d'authentification termine son initialisation. Cette page se rechargera seule."));
        rules.createRuleCenter(rules.createRuleLabelLeft(
                "The authentication service is finishing its startup. This page will reload by itself."));

        // Indeterminate, like Vaadin's own frontend-build screen: T10 has no idea how far along it
        // is — migrations, then the admin bootstrap, whose cost depends on the machine. A bar
        // showing a percentage here would be inventing one, and a progress bar that lies is worse
        // than none. Indeterminate says the only true thing: work is happening, wait.
        ProgressBar progress = new ProgressBar();
        progress.setIndeterminate(true);
        progress.setWidth("18rem");
        rules.createRuleCenter(progress);

        getContent().add(new MainContent(rules));

        // Client-side so it keeps working even though the server is still busy. The reload lands
        // back in beforeEnter, which is where the loop ends once initialisation is done.
        UI.getCurrent().getPage().executeJs(
                "setTimeout(function () { window.location.reload(); }, $0);",
                RELOAD_AFTER_SECONDS * 1000);
    }
}
