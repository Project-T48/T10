package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.service.OidcConnectivityTester;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.enums.OidcWellKnownProvider;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProbeResult;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.vaadinUi.components.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.*;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;
import jakarta.annotation.Nullable;

import java.util.List;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * Admin/setup form for the generic OIDC connector — picking a well-known provider (or CUSTOM)
 * auto-fills the issuer URL; the actual authorization/token/jwks endpoints are never entered by
 * hand, they're resolved via {@link AppContext#registerOidcProviderByDiscovery} at submit time (a
 * blocking network call to the issuer's /.well-known/openid-configuration).
 */
public class OidcConnector extends Composite<VerticalLayout> {

    private final String realmId;

    public OidcConnector(AppConfig realmConfig, @Nullable OidcProviderConfig oidcConfig, boolean displayListOidc, @Nullable Popup popup) {
        this.realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        TextField issuerUrlField = new TextField();
        issuerUrlField.setReadOnly(false);

        if (displayListOidc && !Oidc.listOidcProviders(realmConfig.getRealmId()).isEmpty()) {
            if (popup != null) {
                Div cardParticularDev = new CardContainer().createCardParticularDev();
                cardParticularDev.setText(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10KeyOIDCTitleActual", VaadinSession.getCurrent()));
                popup.addHeader(rules.createRuleCenter(cardParticularDev));
            } else {
                CardContainer actualTitleCardContainer = new CardContainer();
                actualTitleCardContainer.createCardParticularDev(rules.createTitle(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10KeyOIDCTitleActual", VaadinSession.getCurrent())));
                formContainer.add(actualTitleCardContainer);
            }

        }

        // A probe that has come back: shown before anything else, since it is the answer to the
        // question that brought the admin here (see Oidc#handleOidcProbe).
        Oidc.consumeProbeResult(session)
                .ifPresent(probe -> formContainer.add(probeReport(probe, rules, session)));

        if (displayListOidc && !Oidc.listUsableOidcProviders(this.realmId).isEmpty()) {
            formContainer.add(probeLauncher(rules, session));
        }

        formContainer.add(rules.createTitle(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcConnectTitle", session)));
        // The providers already connected, with their edit and delete actions: listed on the tab,
        // not again in the popup that edits one of them, over the same list.
        if (displayListOidc) {
            WidgetOidc oidcWidget = new WidgetOidc(realmConfig, true, false);
            formContainer.add(oidcWidget);
        }

        if (oidcConfig == null) {
            Select<OidcWellKnownProvider> providerSelect = new Select<>();
            providerSelect.setItems(OidcWellKnownProvider.values());
            providerSelect.setValue(OidcWellKnownProvider.CUSTOM);
            formContainer.add(new SelectRow<>(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10ProviderLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderHelp", session), providerSelect));

            providerSelect.addValueChangeListener(event -> {
                OidcWellKnownProvider selected = event.getValue();
                boolean isCustom = selected == null || selected == OidcWellKnownProvider.CUSTOM;
                issuerUrlField.setReadOnly(!isCustom);
                issuerUrlField.setValue(isCustom ? "" : selected.getIssuerUrl());
            });
        }
        issuerUrlField.setId("issuerUrl");
        issuerUrlField.setWidthFull();
        issuerUrlField.setRequired(true);
        if (oidcConfig != null) issuerUrlField.setValue(oidcConfig.issuer());
        issuerUrlField.setPlaceholder(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcIssuerUrlPlaceholder", session));
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcIssuerUrlLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcIssuerUrlHelp", session), issuerUrlField));

        // Preset providers: issuer is fixed and known, no point letting it be edited/mistyped.

        // providerId is an internal identifier (used in the OIDC callback URL)
        TextField providerIdField = new TextField();
        providerIdField.setId("providerId");
        providerIdField.setValue(oidcConfig != null ? oidcConfig.providerId() : RandomText.generate(Length.idShort));
        providerIdField.setWidthFull();
        providerIdField.setRequired(true);
        providerIdField.setReadOnly(true);
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderIdLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderIdHelp", session), providerIdField));

        TextField displayNameField = new TextField();
        displayNameField.setId("displayName");
        if (oidcConfig != null) displayNameField.setValue(oidcConfig.displayName());

        displayNameField.setWidthFull();
        displayNameField.setPlaceholder(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDisplayNamePlaceholder", session));
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDisplayNameLabel", session), displayNameField));

        TextField clientIdField = new TextField();
        clientIdField.setId("clientId");
        if (oidcConfig != null) clientIdField.setValue(oidcConfig.clientId());
        clientIdField.setWidthFull();
        clientIdField.setRequired(true);
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientIdLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientIdHelp", session), clientIdField));

        PasswordField clientSecretField = new PasswordField();
        clientSecretField.setId("clientSecret");
        // A secret the vault lost reads as none: the field waits for it to be entered again.
        if (oidcConfig != null) clientSecretField.setValue(oidcConfig.clientSecret() != null ? oidcConfig.clientSecret() : "");
        clientSecretField.setWidthFull();
        clientSecretField.setRequired(true);
        formContainer.add(new PasswordFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientSecretLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientSecretHelp", session), clientSecretField));

        // Not all conformant OIDC providers emit email_verified
        Checkbox requireEmailVerifiedCheckbox = new Checkbox();
        requireEmailVerifiedCheckbox.setValue(oidcConfig == null || oidcConfig.requireEmailVerified());
        formContainer.add(new ToggleButtonRow(
                Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcRequireEmailVerifiedLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcRequireEmailVerifiedHelp", session),
                requireEmailVerifiedCheckbox));

        // What the provider is asked at each sign-in.
        Select<OidcPrompt> promptSelect = new Select<>();
        promptSelect.setItems(OidcPrompt.values());
        promptSelect.setItemLabelGenerator(prompt -> Prefs.translate(this.realmId, I18nName.account.getValue(), prompt.getLabelKey(), session));
        promptSelect.setValue(oidcConfig != null ? oidcConfig.prompt() : OidcPrompt.DEFAULT);
        formContainer.add(new SelectRow<>(
                Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcPromptLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcPromptHelp", session),
                promptSelect));

        // Off by default: the provider refuses to send the browser back to an address not declared
        // there, and the help names the one to declare.
        Checkbox logoutAtProviderCheckbox = new Checkbox();
        logoutAtProviderCheckbox.setValue(oidcConfig != null && oidcConfig.logoutAtProvider());
        String logoutHelp = translate("T10OidcLogoutAtProviderHelp", session)
                .replace("{0}", RequestOrigin.absoluteUrl("/login"));
        if (oidcConfig != null && oidcConfig.discovery() != null && oidcConfig.discovery().endSessionEndpoint() == null) {
            logoutHelp += " " + translate("T10OidcLogoutAtProviderUnavailable", session);
        }
        formContainer.add(new ToggleButtonRow(translate("T10OidcLogoutAtProviderLabel", session), logoutHelp,
                logoutAtProviderCheckbox));

        // Discovery (issuer reachable, valid endpoints) already runs as part of "Connect"
        Button testButton = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10ButtonTest", session));
        Button connectButton = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10ButtonConnect", session));
        connectButton.setEnabled(false);

        Runnable invalidateTest = () -> connectButton.setEnabled(false);
        issuerUrlField.addValueChangeListener(event -> invalidateTest.run());
        providerIdField.addValueChangeListener(event -> invalidateTest.run());
        clientIdField.addValueChangeListener(event -> invalidateTest.run());
        clientSecretField.addValueChangeListener(event -> invalidateTest.run());

        testButton.addClickListener(event -> {
            if (issuerUrlField.isEmpty() || providerIdField.isEmpty() || clientIdField.isEmpty() || clientSecretField.isEmpty()) {
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcFieldsRequired", session), SnackBar.Type.ERROR).show();
                return;
            }
            try {
                OidcProviderConfig discovered = Oidc.discoverOidcProvider(
                        providerIdField.getValue(), providerIdField.getValue(), issuerUrlField.getValue(),
                        clientIdField.getValue(), clientSecretField.getValue(), null, requireEmailVerifiedCheckbox.getValue(),
                        promptSelect.getValue());
                OidcConnectivityTester.Result result = OidcConnectivityTester.testClientCredentials(discovered);
                new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
                connectButton.setEnabled(result.success());
            } catch (OidcVerificationException e) {
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDiscoveryFailed", session) + " " + e.getMessage(), SnackBar.Type.ERROR).show();
                connectButton.setEnabled(false);
            }
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton));

        connectButton.addClickListener(event -> {
            if (issuerUrlField.isEmpty() || providerIdField.isEmpty() || clientIdField.isEmpty() || clientSecretField.isEmpty()) {
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcFieldsRequired", session), SnackBar.Type.ERROR).show();
                return;
            }

            String displayName = displayNameField.isEmpty() ? providerIdField.getValue() : displayNameField.getValue();

            try {
                Oidc.registerOidcProviderByDiscovery(
                        realmId, providerIdField.getValue(), displayName, issuerUrlField.getValue(),
                        clientIdField.getValue(), clientSecretField.getValue(), null, requireEmailVerifiedCheckbox.getValue(),
                        promptSelect.getValue(), logoutAtProviderCheckbox.getValue());
                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "oidc.connect",
                        "providerId=" + providerIdField.getValue() + ", issuer=" + issuerUrlField.getValue()
                                + ", prompt=" + promptSelect.getValue()
                                + ", logoutAtProvider=" + logoutAtProviderCheckbox.getValue());
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcConnectedSuccess", session)
                        .replace("{0}", providerIdField.getValue()), SnackBar.Type.SUCCESS).show();
            } catch (Exception e) {
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDiscoveryFailed", session) + " " + e.getMessage(), SnackBar.Type.ERROR).show();
            }
        });
        formContainer.add(new ButtonRow(buttonBlue, connectButton));

        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    /** Launches a real sign-in that stops before signing anybody in. */
    private Component probeLauncher(Rules rules, VaadinSession session) {
        FormComponent container = new FormComponent();
        container.add(rules.createTitle(translate("T10OidcProbeTitle", session)));
        container.add(rules.createRuleLabelLeft(translate("T10OidcProbeHelp", session)));

        Select<OidcProviderConfig> providerSelect = new Select<>();
        // Only a provider that can sign in can be probed.
        List<OidcProviderConfig> providers = Oidc.listUsableOidcProviders(this.realmId);
        providerSelect.setItems(providers);
        providerSelect.setItemLabelGenerator(OidcProviderConfig::displayName);
        providerSelect.setValue(providers.getFirst());

        Button probeButton = new Button(translate("T10OidcProbeButton", session));
        probeButton.addClickListener(e -> {
            OidcProviderConfig target = providerSelect.getValue();
            if (target == null) {
                new SnackBar(translate("T10SnackbarFormInvalid", session), SnackBar.Type.ERROR).show();
                return;
            }
            try {
                String url = Oidc.buildOidcProbeUrl(this.realmId, target.providerId(),
                        WidgetOidc.callbackUri(this.realmId, target.providerId()), session);
                UI.getCurrent().getPage().setLocation(url);
            } catch (IllegalArgumentException refused) {
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            }
        });

        container.createMultiColumnRow(new SelectRow<>(translate("T10ProviderLabel", session), providerSelect),
                new ButtonRow(buttonBlue, probeButton));
        return container;
    }

    /** What the provider answered, and what T10 read in it. */
    private Component probeReport(OidcProbeResult probe, Rules rules, VaadinSession session) {
        FormComponent report = new FormComponent();
        report.add(rules.createTitle(translate("T10OidcProbeResultTitle", session) + " — " + probe.providerId()));

        if (!probe.succeeded()) {
            report.add(rules.createRuleLabelLeft(translate("T10OidcProbeFailed", session) + " " + probe.failure()));
            return report;
        }

        // The verdict first: it is the whole answer, and the claim lists below are the evidence.
        report.add(rules.createRuleLabelLeft(probe.verdict()));
        report.add(rules.createRuleGuideLine());
        report.add(rules.createRuleLabelLeft(translate("T10OidcProbeResolved", session)));
        report.add(rules.createRuleLabelLeft("• " + translate("T10Email", session) + ": "
                + orDash(probe.resolvedEmail()) + "   " + probe.emailClaimsTried()));
        report.add(rules.createRuleLabelLeft("• " + translate("T10OidcRequireEmailVerifiedLabel", session) + ": "
                + (probe.resolvedEmailVerified() == null ? "—" : probe.resolvedEmailVerified())
                + "   " + probe.emailVerifiedClaimsTried()));
        report.add(rules.createRuleLabelLeft("• " + translate("T10Username", session) + ": "
                + orDash(probe.resolvedUsername()) + "   " + probe.usernameClaimsTried()));

        report.add(rules.createRuleGuideLine());
        report.add(rules.createRuleLabelLeft(translate("T10OidcProbeIdToken", session)));
        probe.idTokenClaims().forEach((name, value) ->
                report.add(rules.createRuleLabelLeft("    " + name + " = " + value)));

        if (!probe.userInfoClaims().isEmpty()) {
            report.add(rules.createRuleLabelLeft(translate("T10OidcProbeUserInfo", session)));
            probe.userInfoClaims().forEach((name, value) ->
                    report.add(rules.createRuleLabelLeft("    " + name + " = " + value)));
        }
        report.add(rules.createRuleGuideLine());
        return report;
    }

    private static String orDash(String value) {
        return (value == null || value.isBlank()) ? "—" : value;
    }

    private String translate(String key, VaadinSession session) {
        return Prefs.translate(this.realmId, I18nName.account.getValue(), key, session);
    }
}
