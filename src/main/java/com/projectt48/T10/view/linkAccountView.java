package com.projectt48.T10.view;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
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
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.CheckboxRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;

/**
 * Links the identity of an account the visitor is logged into to one more realm — the explicit request
 * that replaces the silent joining a registration used to do (Accounts#linkAccountToRealm).
 * <p>
 * The visitor picks the account that proves the identity among those this session is logged into, types
 * its password again, then picks the realm to join — only realms open to sign-ups where the identity has
 * no account yet — and the username and password of the new account. Nothing happens without the
 * explicit request ticked.
 * <p>
 * The new account is not logged in: its rescue keys are shown, as at a registration, then the visitor is
 * sent to the login page of the realm joined.
 */
@Route("linkAccount")
@AccountRealm(bindsRealm = false, requiredRoleForNoPublicAccess = Role.USER, anyRealm = true)
public class linkAccountView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private AppConfig realmConfig;
    private VaadinSession session;

    public linkAccountView() {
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
        titleCard.createCardParticularDev(rule.createTitle(translate("T10LinkAccountTitle")));
        rule.createRuleCenter(titleCard);
        rule.createRuleGuideLine();

        FormComposant form = new FormComposant();
        form.add(rule.createRuleLabelLeft(translate("T10LinkAccountIntro")));

        // ===== The account that proves the identity =====
        List<AppConfig> sources = Auth.getAuthenticatedRealms(this.session).stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
        Select<AppConfig> sourceSelect = new Select<>();
        sourceSelect.setItems(sources);
        sourceSelect.setItemLabelGenerator(source -> source.getAppName() + " — " + emailOn(source));
        sources.stream()
                .filter(source -> source.getRealmId().equals(this.realmConfig.getRealmId()))
                .findFirst()
                .or(() -> sources.stream().findFirst())
                .ifPresent(sourceSelect::setValue);

        PasswordField sourcePassword = new PasswordField();
        sourcePassword.setWidthFull();

        // ===== The realm to join, and the new account there =====
        Select<AppConfig> targetSelect = new Select<>();
        targetSelect.setItemLabelGenerator(AppConfig::getAppName);

        TextField usernameField = new TextField();
        usernameField.setWidthFull();
        PasswordField newPassword = new PasswordField();
        newPassword.setWidthFull();
        PasswordField confirmPassword = new PasswordField();
        confirmPassword.setWidthFull();

        Checkbox consent = new Checkbox();
        consent.setValue(false);

        Runnable refreshTargets = () -> {
            List<AppConfig> targets = targetsFor(sourceSelect.getValue());
            targetSelect.setItems(targets);
            targetSelect.setEnabled(!targets.isEmpty());
            targetSelect.setHelperText(targets.isEmpty() ? translate("T10LinkAccountNoTarget") : null);
            if (!targets.isEmpty()) {
                targetSelect.setValue(targets.getFirst());
            }
        };
        sourceSelect.addValueChangeListener(e -> refreshTargets.run());
        // The rule of the realm being joined, taken from its live policy.
        targetSelect.addValueChangeListener(e -> newPassword.setHelperText(e.getValue() == null ? null
                : Accounts.getPasswordRequirements(e.getValue().getRealmId(), this.session)));
        refreshTargets.run();

        Button submit = new Button(translate("T10LinkAccountSubmit"));
        submit.addClickListener(e -> submit(sourceSelect.getValue(), sourcePassword, targetSelect.getValue(),
                usernameField, newPassword, confirmPassword, consent));

        form.add(new SelectRow<>(translate("T10LinkAccountSourceLabel"), translate("T10LinkAccountSourceHelp"), sourceSelect, true));
        form.add(new PasswordFieldRow(translate("T10LinkAccountCurrentPassword"), sourcePassword, true));
        form.add(rule.createRuleGuideLine());
        form.add(new SelectRow<>(translate("T10LinkAccountTargetLabel"), translate("T10LinkAccountTargetHelp"), targetSelect, true));
        form.add(new TextFieldRow(translate("T10Username"), usernameField, true));
        form.add(new PasswordFieldRow(translate("T10Password"), newPassword, true));
        form.add(new PasswordFieldRow(translate("T10accountCreateVerifyPassword"), confirmPassword, true));
        form.add(new CheckboxRow(translate("T10LinkAccountConsent"), translate("T10LinkAccountConsentHelp"), consent, true));
        form.add(new ButtonRow(buttonGreen, submit, false));
        rule.createRuleCenter(form);

        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, rule));
    }

    private void submit(AppConfig source, PasswordField sourcePassword, AppConfig target, TextField usernameField,
                        PasswordField newPassword, PasswordField confirmPassword, Checkbox consent) {
        if (source == null || target == null) {
            error("T10LinkAccountNoTarget");
            return;
        }
        if (!consent.getValue()) {
            error("T10LinkAccountConsentRequired");
            return;
        }
        if (usernameField.isEmpty()) {
            error("T10ErrorUsernameRequired");
            return;
        }
        if (newPassword.isEmpty()) {
            error("T10ErrorPasswordRequired");
            return;
        }
        if (!newPassword.getValue().equals(confirmPassword.getValue())) {
            error("T10accountCreateErrorVerifyAndPassword");
            return;
        }

        String linkedIdUser;
        try {
            Optional<String> linked = Accounts.linkAccountToRealm(source.getRealmId(), sourcePassword.getValue(),
                    target.getRealmId(), usernameField.getValue(), newPassword.getValue(), this.session);
            if (linked.isEmpty()) {
                error("T10SnackbarConfEditError");
                return;
            }
            linkedIdUser = linked.get();
        } catch (IdentityProofRefusedException refused) {
            sourcePassword.clear();
            error("T10LinkAccountPasswordRefused");
            return;
        } catch (TooManyAttemptsException locked) {
            new SnackBar(translate("T10SnackbarTooManyAttempts") + " (" + locked.getRetryAfterSeconds() + "s)",
                    SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }

        new SnackBar(translate("T10LinkAccountDone"), SnackBar.Type.SUCCESS).show();
        showRescueKeys(target, linkedIdUser);
    }

    /**
     * The new account's rescue keys, shown once, as a registration shows them: without them the account
     * could neither recover its access nor confirm an export or a deletion of its data. Closing the popup
     * leads to the login page of the realm joined.
     */
    private void showRescueKeys(AppConfig target, String idUser) {
        List<String> keys = RescueKeys.regenerateRescueKeys(target.getRealmId(), idUser, false);
        // Not modal: a modal popup has no close button, and the keys offer no way on of their own.
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        popup.add(new DisplaySecureKey(target.getRealmId(), keys, popup));
        // Both close callbacks fire: leave once.
        boolean[] left = {false};
        Runnable toLogin = () -> {
            if (left[0]) {
                return;
            }
            left[0] = true;
            // loginView does not move the session's realm itself.
            Realms.setRequestedRealm(target.getRealmId(), this.session);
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

    /** Realms this identity may join: open to sign-ups, not T10's own, and where it has no account yet. */
    private List<AppConfig> targetsFor(AppConfig source) {
        if (source == null) {
            return List.of();
        }
        String idUser = idUserOn(source);
        List<String> linked = (idUser == null) ? List.of() : AppContext.get().getUserService().realmIds(idUser);
        return Realms.getAllRealmIds().stream()
                .filter(realmId -> !linked.contains(realmId))
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .filter(config -> !config.isTechnicalRealm() && config.isSelfRegistrationAllowed())
                .toList();
    }

    private String idUserOn(AppConfig realm) {
        return Accounts.getCurrentUser(realm.getRealmId(), this.session).map(PublicUserInfo::idUser).orElse(null);
    }

    private String emailOn(AppConfig realm) {
        String idUser = idUserOn(realm);
        return idUser == null ? "" : AppContext.get().getUserService().email(idUser);
    }

    private void error(String key) {
        new SnackBar(translate(key), SnackBar.Type.ERROR).show();
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key, this.session);
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, "T10PageTitleLinkAccount", VaadinSession.getCurrent());
    }
}
