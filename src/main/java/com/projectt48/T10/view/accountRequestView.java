package com.projectt48.T10.view;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;

/**
 * The registrations somebody filed with this visitor's address, on realms where they have no account
 * yet — theirs to approve or to refuse, and nobody else's.
 * <p>
 * This is what replaced joining an identity by typing its address. A registration on an address
 * already known files a request instead of an account (see AccountVerifiedService); that request
 * appears here, for the person the address belongs to. Approving creates the account on that realm,
 * for the same identity, with the username and password the registration was filed with — which is
 * also how this visitor gives themselves an account on one more realm: register there, then approve
 * it from here.
 * <p>
 * The password of the account they are logged into is asked again: the proof that the person in
 * front of the screen owns the address, not somebody sitting at a session left open. Refusing asks
 * for nothing — it creates nothing.
 * <p>
 * The account created is not logged into: its rescue keys are shown, as at any registration, then
 * the visitor is sent to the login page of the realm concerned.
 */
@Route("accountRequests")
@AccountRealm(bindsRealm = false, requiredRoleForNoPublicAccess = Role.USER, anyRealm = true)
public class accountRequestView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private static final DateTimeFormatter WHEN = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private AppConfig realmConfig;
    private VaadinSession session;

    public accountRequestView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        this.session = event.getUI().getSession();
        this.realmConfig = Realms.getCurrentRealmConfig(this.session);
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), this.session)) {
            Forward.to(event, loginView.class);
            return;
        }
        boolean darkTheme = Prefs.isDarkTheme(this.session);
        T48Theme.apply(darkTheme);
        new PlayCircleAnimation(this, PlayCircleAnimation.getAnimationStyleByTheme(darkTheme), this::content);
    }

    private void content() {
        Rules rule = new Rules();
        CardContainer titleCard = new CardContainer();
        titleCard.createCardParticularDev(rule.createTitle(translate("T10AccountRequestsTitle")));
        rule.createRuleCenter(titleCard);
        rule.createRuleGuideLine();

        FormComposant form = new FormComposant();
        form.add(rule.createRuleLabelLeft(translate("T10AccountRequestsIntro")));

        List<AccountRequest> requests = Accounts.myPendingAccountRequests(this.realmConfig.getRealmId(), this.session);
        if (requests.isEmpty()) {
            form.add(rule.createRuleLabelLeft(translate("T10AccountRequestsNone")));
            rule.createRuleCenter(form);
            getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, rule));
            return;
        }

        Select<AccountRequest> requestSelect = new Select<>();
        requestSelect.setItems(requests);
        requestSelect.setItemLabelGenerator(this::label);
        requestSelect.setValue(requests.getFirst());

        PasswordField currentPassword = new PasswordField();
        currentPassword.setWidthFull();

        Button approve = new Button(translate("T10AccountRequestsApprove"));
        approve.addClickListener(event -> approve(requestSelect.getValue(), currentPassword));

        Button refuse = new Button(translate("T10AccountRequestsRefuse"));
        refuse.addClickListener(event -> refuse(requestSelect.getValue()));

        form.add(new SelectRow<>(translate("T10AccountRequestsLabel"), translate("T10AccountRequestsHelp"), requestSelect, true));
        form.add(new PasswordFieldRow(translate("T10AccountRequestsCurrentPassword"), currentPassword, true));
        form.add(new ButtonRow(buttonGreen, approve, false));
        form.add(new ButtonRow(buttonGrey, refuse, false));
        rule.createRuleCenter(form);

        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, rule));
    }

    /** "Realm — filed on <date>, kept until <date>": what the person needs to decide. */
    private String label(AccountRequest request) {
        String realmName = Realms.getRealmConfig(request.realmId())
                .map(AppConfig::getAppName)
                .orElse(request.realmId());
        return realmName + " — " + translate("T10AccountRequestsFiledOn") + " " + WHEN.format(Instant.ofEpochMilli(request.createdAt()))
                + " — " + translate("T10AccountRequestsKeptUntil") + " " + WHEN.format(Instant.ofEpochMilli(request.expiresAt()));
    }

    private void approve(AccountRequest request, PasswordField currentPassword) {
        if (request == null) {
            return;
        }
        if (currentPassword.isEmpty()) {
            error("T10ErrorPasswordRequired");
            return;
        }
        String idUser;
        try {
            Optional<String> created = Accounts.approveAccountRequest(this.realmConfig.getRealmId(),
                    currentPassword.getValue(), request.idRequest(), this.session);
            if (created.isEmpty()) {
                error("T10SnackbarConfEditError");
                return;
            }
            idUser = created.get();
        } catch (IdentityProofRefusedException refused) {
            currentPassword.clear();
            error("T10AccountRequestsPasswordRefused");
            return;
        } catch (TooManyAttemptsException locked) {
            new SnackBar(translate("T10SnackbarTooManyAttempts") + " (" + locked.getRetryAfterSeconds() + "s)",
                    SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }

        new SnackBar(translate("T10AccountRequestsDone"), SnackBar.Type.SUCCESS).show();
        showRescueKeys(request.realmId(), idUser);
    }

    private void refuse(AccountRequest request) {
        if (request == null) {
            return;
        }
        try {
            Accounts.refuseAccountRequest(this.realmConfig.getRealmId(), request.idRequest(), this.session);
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }
        new SnackBar(translate("T10AccountRequestsRefusedDone"), SnackBar.Type.SUCCESS).show();
        UI.getCurrent().getPage().reload();
    }

    /**
     * The new account's rescue keys, shown once, as a registration shows them: without them the
     * account could neither recover its access nor confirm an export or a deletion of its data.
     * Closing the popup leads to the login page of the realm concerned.
     */
    private void showRescueKeys(String realmId, String idUser) {
        List<String> keys = RescueKeys.regenerateRescueKeys(realmId, idUser, false);
        // Not modal: a modal popup has no close button, and the keys offer no way on of their own.
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        popup.add(new DisplaySecureKey(realmId, keys, popup));
        // Both close callbacks fire: leave once.
        boolean[] left = {false};
        Runnable toLogin = () -> {
            if (left[0]) {
                return;
            }
            left[0] = true;
            // loginView does not move the session's realm itself.
            Realms.setRequestedRealm(realmId, this.session);
            UI.getCurrent().navigate(loginView.class);
        };
        popup.setPopupStateListener(new Popup.PopupStateListener() {
            @Override
            public void onOpen() {
            }

            @Override
            public void onCloseByButton() {
                toLogin.run();
            }

            @Override
            public void onClose() {
                toLogin.run();
            }
        });
        popup.open();
    }

    private void error(String key) {
        new SnackBar(translate(key), SnackBar.Type.ERROR).show();
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key, this.session);
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, "T10PageTitleAccountRequests", VaadinSession.getCurrent());
    }
}
