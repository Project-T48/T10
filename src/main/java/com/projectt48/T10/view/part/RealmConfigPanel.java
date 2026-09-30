package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.form.row.ToggleButtonRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

public class RealmConfigPanel extends Composite<VerticalLayout> {

    public RealmConfigPanel(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        formContainer.add(rules.createTitle(
                Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigTitle", session) + " — " + realmId));

        TextField appNameField = new TextField();
        appNameField.setId("appName");
        appNameField.setValue(realmConfig.getAppName());
        appNameField.setWidthFull();
        appNameField.setRequired(true);
        formContainer.add(new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigAppNameLabel", session), appNameField));

        Checkbox darkThemeCheckbox = new Checkbox();
        darkThemeCheckbox.setValue(realmConfig.isDarkTheme());
        formContainer.add(new ToggleButtonRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigDarkThemeLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigDarkThemeHelp", session), darkThemeCheckbox));

        Checkbox defaultRealmCheckbox = new Checkbox();
        defaultRealmCheckbox.setValue(realmConfig.isDefaultRealm());
        defaultRealmCheckbox.setReadOnly(realmConfig.isDefaultRealm());
        defaultRealmCheckbox.addClickListener(event -> {
            if (realmConfig.isDefaultRealm()) {
                return;
            }
            // Consequential, one-way action (moves the default off whichever realm currently has
            // it)
            defaultRealmCheckbox.setValue(false);

            ConfirmDialog confirmDialog = new ConfirmDialog();
            confirmDialog.setHeader(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSetDefaultConfirmTitle", session));
            confirmDialog.setText("\"" + realmId + "\" — " + Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSetDefaultConfirmText", session));
            confirmDialog.setConfirmText(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonConfirm", session));
            confirmDialog.setCancelText(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonCancel", session));
            confirmDialog.setCancelable(true);
            confirmDialog.addConfirmListener(confirmEvent -> {
                Realms.setDefaultRealm(realmId);
                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "realm.setDefault", "new default realm");
                new SnackBar("\"" + realmId + "\" " + Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSetDefaultSuccess", session), SnackBar.Type.SUCCESS).show();
                UI.getCurrent().refreshCurrentRoute(true);
            });
            confirmDialog.open();
        });
        formContainer.getContent().add(new ToggleButtonRow(
                realmConfig.isDefaultRealm()
                        ? Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigIsDefaultLabel", session)
                        : Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSetDefaultLabel", session),
                Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigDefaultRealmHelp", session),
                defaultRealmCheckbox));

        Checkbox selfRegistrationCheckbox = new Checkbox();
        selfRegistrationCheckbox.setValue(realmConfig.isSelfRegistrationAllowed());
        formContainer.add(new ToggleButtonRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSelfRegLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSelfRegHelp", session), selfRegistrationCheckbox));

        // What AppConfig#withAccountVerification declares in code: registrations wait for an
        // administrator of the realm.
        Checkbox accountVerificationCheckbox = new Checkbox();
        accountVerificationCheckbox.setValue(realmConfig.isAccountVerificationRequired());
        formContainer.add(new ToggleButtonRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigAccountVerificationLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigAccountVerificationHelp", session), accountVerificationCheckbox));

        // Closed set of durations, as the code declares them
        Select<AutomaticDeleteVerifiedAccount> requestMaxKeepSelect = new Select<>();
        requestMaxKeepSelect.setItems(AutomaticDeleteVerifiedAccount.values());
        requestMaxKeepSelect.setItemLabelGenerator(d -> Prefs.translate(realmId, I18nName.account.getValue(), d.getLabelKey(), session));
        requestMaxKeepSelect.setValue(realmConfig.getAccountRequestMaxKeep());
        requestMaxKeepSelect.setEmptySelectionAllowed(false);
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigRequestMaxKeepLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigRequestMaxKeepHelp", session), requestMaxKeepSelect));

        Checkbox loginEnabledCheckbox = new Checkbox();
        loginEnabledCheckbox.setValue(realmConfig.isLoginAllowed());
        formContainer.add(new ToggleButtonRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigLoginEnabledLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigLoginEnabledHelp", session), loginEnabledCheckbox));

        // Closed set of durations rather than a free field
        Select<SessionTimeout> sessionTimeoutSelect = new Select<>();
        sessionTimeoutSelect.setItems(SessionTimeout.values());
        sessionTimeoutSelect.setItemLabelGenerator(t -> Prefs.translate(realmId, I18nName.account.getValue(), t.getLabelKey(), session));
        sessionTimeoutSelect.setValue(realmConfig.getSessionTimeout());
        sessionTimeoutSelect.setEmptySelectionAllowed(false);
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSessionTimeoutLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSessionTimeoutHelp", session), sessionTimeoutSelect));

        Button saveButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonSave", session));
        saveButton.addClickListener(event -> {
            if (appNameField.isEmpty()) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigAppNameRequired", session), SnackBar.Type.ERROR).show();
                return;
            }
            Realms.setRealmConfigOverride(realmId, appNameField.getValue(), darkThemeCheckbox.getValue(),
                    selfRegistrationCheckbox.getValue(), !loginEnabledCheckbox.getValue(), sessionTimeoutSelect.getValue(),
                    accountVerificationCheckbox.getValue(), requestMaxKeepSelect.getValue());
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "realm.save",
                    "appName=" + appNameField.getValue() + ", darkTheme=" + darkThemeCheckbox.getValue()
                            + ", selfRegistration=" + selfRegistrationCheckbox.getValue() + ", loginEnabled=" + loginEnabledCheckbox.getValue()
                            + ", sessionTimeout=" + sessionTimeoutSelect.getValue().getMinutes() + "min"
                            + ", accountVerification=" + accountVerificationCheckbox.getValue()
                            + ", accountRequestMaxKeep=" + requestMaxKeepSelect.getValue().getMinutes() + "min");
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10RealmConfigSaved", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });
        formContainer.add(new ButtonRow(buttonBlue, saveButton));

        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }
}
