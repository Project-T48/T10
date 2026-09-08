package com.projectt48.T10.testingView;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.realm.T11;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.maincontent.MainContent;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Route;

/**
 * Page d'accueil de l'administration Prism. Volontairement minimale : la navigation
 * vers les autres pages (prism, prismClients, prismDiagnostic) est gérée par le menu global de l'application.
 */
@Route("prismClients")
@AccountRealm(access = RouteAccess.PRIVATE, valueRealm = T11.class, requiredRoleForNoPublicAccess = Role.ADMIN)
public class indexView extends Composite<VerticalLayout> implements BeforeEnterObserver {


    public indexView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {

        new PlayCircleAnimation(this, PlayCircleAnimation.AnimationStyle.DARK, this::content);
    }

    private void content() {
        CardContainer mainContainer = new CardContainer();
        Rules ruleCenter = new Rules();

        mainContainer.createCardParticularDev(
                ruleCenter.createTitle("prismHomeTitle"),
                ruleCenter.createRuleLabelLeft("prismHomeSubtitle")
        );
        ruleCenter.createRuleCenter(mainContainer);

        getContent().add(new MainContent(ruleCenter));
    }
}
