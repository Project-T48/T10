package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.captcha.CaptchaConnectivityTester;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;

/**
 * Admin/setup form for a realm's CAPTCHA gate (see AppContext#setCaptchaConfig/resetCaptchaConfig,
 * CaptchaConfigService). Pre-filled with the current EFFECTIVE values (resolveCaptchaConfig(config,
 * false) — i.e. the admin override if one already exists, else the host's static
 * AppConfig#withCaptcha() value), same persisted/idempotent pattern as formOidcConnector /
 * formRealmConfig. Not the resolver's allRealm=true fallback chain (that's only for anonymous
 * views picking a config to render/verify against) — this form always edits the ONE realm it was
 * given.
 */
public class CaptchaConfig extends Composite<VerticalLayout> {

    public CaptchaConfig(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        AppConfig effective = Captcha.resolveConfig(realmId).orElse(realmConfig);

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();
        Div container = new Div();
        container.setVisible(effective.getCaptchaProvider() != CaptchaProvider.NONE);
        formContainer.add(new Rules().createTitle(
                Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigTitle", session) + " — " + realmId));

        Select<CaptchaProvider> providerSelect = new Select<>();
        providerSelect.setItems(CaptchaProvider.values());
        providerSelect.setValue(effective.getCaptchaProvider());
        providerSelect.addValueChangeListener(event -> container.setVisible(event.getValue() != CaptchaProvider.NONE));
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10ProviderLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaProviderHelp", session), providerSelect, true));

        TextField siteKeyField = new TextField();
        siteKeyField.setId("captchaSiteKey");
        siteKeyField.setValue(effective.getCaptchaSiteKey() != null ? effective.getCaptchaSiteKey() : "");
        siteKeyField.setWidthFull();
        container.add(new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSiteKeyLabel", session), siteKeyField, true));

        PasswordField secretKeyField = new PasswordField();
        secretKeyField.setId("captchaSecretKey");
        secretKeyField.setValue(effective.getCaptchaSecretKey() != null ? effective.getCaptchaSecretKey() : "");
        secretKeyField.setWidthFull();
        container.add(new PasswordFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaSecretKeyLabel", session), secretKeyField, true));

        formContainer.add(container);

        // Turnstile is the only provider with an external service whose config can silently be
        // wrong (a bad/mismatched secretKey) — gate Save behind a real Cloudflare check for it,
        // same discipline as DbConfig's "test before save". Altcha needs no such gate: T10 itself
        // issues and verifies its own challenges, there's no external config to get wrong.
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
        // A key typed in calls for a new test only where there is one to pass (Turnstile). Disabling
        // Save for every provider left Altcha's disabled once its keys were typed, until the provider
        // was chosen a second time.
        siteKeyField.addValueChangeListener(event -> refreshGate.run());
        secretKeyField.addValueChangeListener(event -> refreshGate.run());

        testButton.addClickListener(event -> {
            CaptchaConnectivityTester.Result result = CaptchaConnectivityTester.testTurnstile(secretKeyField.getValue());
            new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
            saveButton.setEnabled(result.success());
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton, false));

        saveButton.addClickListener(event -> {
            CaptchaProvider provider = providerSelect.getValue() != null ? providerSelect.getValue() : CaptchaProvider.NONE;
            if (provider != CaptchaProvider.NONE && (siteKeyField.isEmpty() || secretKeyField.isEmpty())) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaKeysRequired", session) + " " + provider + ".", SnackBar.Type.ERROR).show();
                return;
            }
            Captcha.setConfig(realmId, provider, siteKeyField.getValue(), secretKeyField.getValue());
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "captcha.save",
                    "provider=" + provider);
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigSaved", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });
        formContainer.add(new ButtonRow(buttonBlue, saveButton, false));

        Button resetButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonResetDefault", session));
        resetButton.addClickListener(event -> {
            Captcha.resetConfig(realmId);
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "captcha.reset", "reverted to host default");
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10CaptchaConfigReset", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });
        formContainer.add(new ButtonRow(buttonGrey, resetButton, false));

        getContent().add(formContainer);
    }
}
