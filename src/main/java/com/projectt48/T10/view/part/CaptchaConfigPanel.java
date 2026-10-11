package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.captcha.AltchaStandIn;
import com.projectt48.T10.captcha.CaptchaConnectivityTester;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import java.util.Optional;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/**
 * Admin/setup form for a realm's CAPTCHA gate (see AppContext#setCaptchaConfig/resetCaptchaConfig,
 * CaptchaConfigService).
 */
public class CaptchaConfigPanel extends Composite<VerticalLayout> {

    public CaptchaConfigPanel(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        AppConfig effective = Captcha.resolveConfig(realmId).orElse(realmConfig);
        // A key the vault lost: what was recorded is shown, its secret waiting to be entered again —
        // never the key ALTCHA stands in with meanwhile (AltchaStandIn).
        Optional<CaptchaConfig> lost = Captcha.storedConfig(realmId).filter(CaptchaConfig::secretLost);
        CaptchaProvider shownProvider = lost.map(CaptchaConfig::provider).orElse(effective.getCaptchaProvider());
        String shownSiteKey = lost.map(CaptchaConfig::siteKey).orElse(effective.getCaptchaSiteKey());
        String shownSecretKey = lost.isPresent() ? null : effective.getCaptchaSecretKey();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);
        Div container = new Div();
        container.setVisible(shownProvider != CaptchaProvider.NONE);
        formContainer.add(new Rules().createTitle(
                Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigTitle", session) + " — " + realmId));
        if (lost.isPresent()) {
            formContainer.add(DbPlaceText.callout(Tone.WARNING,
                    Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSecretLostTitle", session),
                    Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSecretLost", session)));
        }

        Select<CaptchaProvider> providerSelect = new Select<>();
        providerSelect.setItems(CaptchaProvider.values());
        providerSelect.setValue(shownProvider);
        providerSelect.addValueChangeListener(event -> container.setVisible(event.getValue() != CaptchaProvider.NONE));
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10ProviderLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaProviderHelp", session), providerSelect));

        TextField siteKeyField = new TextField();
        siteKeyField.setId("captchaSiteKey");
        siteKeyField.setValue(shownSiteKey != null ? shownSiteKey : "");
        siteKeyField.setWidthFull();
        container.add(new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSiteKeyLabel", session), siteKeyField));

        PasswordField secretKeyField = new PasswordField();
        secretKeyField.setId("captchaSecretKey");
        secretKeyField.setValue(shownSecretKey != null ? shownSecretKey : "");
        secretKeyField.setWidthFull();
        container.add(new PasswordFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSecretKeyLabel", session), secretKeyField));

        // An ALTCHA key is T10's own HMAC key: held to the realm's password rule, said here, and
        // one drawn under it on demand.
        String rule = Password.requirementsMessage(realmId, VaadinSessionBridge.toHttpSession(session));
        Div altchaKey = new Div();
        altchaKey.setWidthFull();
        altchaKey.add(new Rules().createRuleLabelLeft(
                Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaAltchaKeyHelp", session) + " " + rule));
        Button generateButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaAltchaKeyGenerate", session),
                event -> secretKeyField.setValue(RandomText.password(realmId, AltchaStandIn.LENGTH)));
        altchaKey.add(new ButtonRow(buttonGrey, generateButton));
        altchaKey.setVisible(shownProvider == CaptchaProvider.ALTCHA);
        providerSelect.addValueChangeListener(event -> altchaKey.setVisible(event.getValue() == CaptchaProvider.ALTCHA));
        container.add(altchaKey);

        formContainer.add(container);

        // Turnstile is the only provider with an external service whose config can silently be
        // wrong (a bad/mismatched secretKey)
        Button testButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonTest", session));
        Button saveButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonSave", session));

        Runnable refreshGate = () -> {
            CaptchaProvider provider = providerSelect.getValue() != null ? providerSelect.getValue() : CaptchaProvider.NONE;
            boolean needsTest = provider == CaptchaProvider.TURNSTILE;
            testButton.setVisible(needsTest);
            saveButton.setEnabled(!needsTest);
        };
        refreshGate.run();
        providerSelect.addValueChangeListener(event -> refreshGate.run());
        // A key typed in calls for a new test only where there is one to pass (Turnstile).
        siteKeyField.addValueChangeListener(event -> refreshGate.run());
        secretKeyField.addValueChangeListener(event -> refreshGate.run());

        testButton.addClickListener(event -> {
            CaptchaConnectivityTester.Result result = CaptchaConnectivityTester.testTurnstile(secretKeyField.getValue());
            new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
            saveButton.setEnabled(result.success());
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton));

        saveButton.addClickListener(event -> {
            CaptchaProvider provider = providerSelect.getValue() != null ? providerSelect.getValue() : CaptchaProvider.NONE;
            if (provider != CaptchaProvider.NONE && (siteKeyField.isEmpty() || secretKeyField.isEmpty())) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaKeysRequired", session) + " " + provider + ".", SnackBar.Type.ERROR).show();
                return;
            }
            try {
                Captcha.setConfig(realmId, provider, siteKeyField.getValue(), secretKeyField.getValue());
            } catch (IllegalArgumentException belowRule) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaAltchaKeyRefused", session)
                        + " " + rule, SnackBar.Type.ERROR).show();
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "captcha.save",
                    "provider=" + provider);
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigSaved", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });
        formContainer.add(new ButtonRow(buttonBlue, saveButton));

        Button resetButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonResetDefault", session));
        resetButton.addClickListener(event -> {
            Captcha.resetConfig(realmId);
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "captcha.reset", "reverted to host default");
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigReset", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });
        formContainer.add(new ButtonRow(buttonGrey, resetButton));

        getContent().add(formContainer);
    }
}
