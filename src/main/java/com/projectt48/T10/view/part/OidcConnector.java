package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.Service.OidcConnectivityTester;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.enums.OidcWellKnownProvider;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProbeResult;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.*;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * Admin/setup form for the generic OIDC connector — picking a well-known provider (or CUSTOM)
 * auto-fills the issuer URL; the actual authorization/token/jwks endpoints are never entered by
 * hand, they're resolved via {@link AppContext#registerOidcProviderByDiscovery} at submit time
 * (a blocking network call to the issuer's /.well-known/openid-configuration).
 * <p>
 * Registration is persisted (see OidcProviderService/confOidcProvider) and idempotent across
 * restarts (AppContext#registerOidcProvider upserts).
 * <p>
 * CAPTCHA protection for this form is enforced at navigation time by AccountSecurityFilter (see
 * AppContext#resolveCaptchaConfig), not here — reaching this form at all already implies the
 * gate for oidcConnectorView's realm context was passed.
 */
public class OidcConnector extends Composite<VerticalLayout> {

    private final String realmId;

    public OidcConnector(AppConfig realmConfig, @Nullable OidcProviderConfig oidcConfig, boolean displayListOidc, @Nullable Popup popup) {
        this.realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComposant formContainer = new FormComposant();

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

        if (displayListOidc && !Oidc.listOidcProviders(this.realmId).isEmpty()) {
            formContainer.add(probeLauncher(rules, session));
        }

        WidgetOidc oidcWidget = new WidgetOidc(realmConfig);
        oidcWidget.adminAction(true);

        formContainer.add(rules.createTitle(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcConnectTitle", session)));
        formContainer.add(oidcWidget);


        if (oidcConfig == null) {
            Select<OidcWellKnownProvider> providerSelect = new Select<>();
            providerSelect.setItems(OidcWellKnownProvider.values());
            providerSelect.setValue(OidcWellKnownProvider.CUSTOM);
            formContainer.add(new SelectRow<>(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10ProviderLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderHelp", session), providerSelect, true));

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
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcIssuerUrlLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcIssuerUrlHelp", session), issuerUrlField, true));

        // Preset providers: issuer is fixed and known, no point letting it be edited/mistyped.


        // providerId is an internal identifier (used in the OIDC callback URL) — generated once
        // at creation via IdUtil and never editable afterwards, so callback URLs stay stable and
        // collision-free regardless of what the admin later renames displayName to.
        TextField providerIdField = new TextField();
        providerIdField.setId("providerId");
        providerIdField.setValue(oidcConfig != null ? oidcConfig.providerId() : IdUtil.generate(Length.idShort));
        providerIdField.setWidthFull();
        providerIdField.setRequired(true);
        providerIdField.setReadOnly(true);
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderIdLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcProviderIdHelp", session), providerIdField, true));

        TextField displayNameField = new TextField();
        displayNameField.setId("displayName");
        if (oidcConfig != null) displayNameField.setValue(oidcConfig.displayName());

        displayNameField.setWidthFull();
        displayNameField.setPlaceholder(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDisplayNamePlaceholder", session));
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDisplayNameLabel", session), displayNameField, true));

        TextField clientIdField = new TextField();
        clientIdField.setId("clientId");
        if (oidcConfig != null) clientIdField.setValue(oidcConfig.clientId());
        clientIdField.setWidthFull();
        clientIdField.setRequired(true);
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientIdLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientIdHelp", session), clientIdField, true));

        PasswordField clientSecretField = new PasswordField();
        clientSecretField.setId("clientSecret");
        if (oidcConfig != null) clientSecretField.setValue(oidcConfig.clientSecret());
        clientSecretField.setWidthFull();
        clientSecretField.setRequired(true);
        formContainer.add(new PasswordFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientSecretLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcClientSecretHelp", session), clientSecretField, true));

        // Not all conformant OIDC providers emit email_verified — it's optional per spec, and
        // several self-hosted/test IdPs never send it even for genuinely verified accounts.
        // Strict (default): a missing/false claim rejects the login. Relaxed: only used once the
        // admin has explicitly vetted THIS provider — an explicit false is still never overridden
        // (see ApiSupport#emailTrustedEnough).
        Checkbox requireEmailVerifiedCheckbox = new Checkbox();
        requireEmailVerifiedCheckbox.setValue(oidcConfig == null || oidcConfig.requireEmailVerified());
        formContainer.add(new ToggleButtonRow(
                Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcRequireEmailVerifiedLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcRequireEmailVerifiedHelp", session),
                requireEmailVerifiedCheckbox, true));

        // What the provider is asked at each sign-in. Left at DEFAULT, a provider that still has its
        // own session sends the same account straight back — the admin decides per provider.
        Select<OidcPrompt> promptSelect = new Select<>();
        promptSelect.setItems(OidcPrompt.values());
        promptSelect.setItemLabelGenerator(prompt -> Prefs.translate(this.realmId, I18nName.account.getValue(), prompt.getLabelKey(), session));
        promptSelect.setValue(oidcConfig != null ? oidcConfig.prompt() : OidcPrompt.DEFAULT);
        formContainer.add(new SelectRow<>(
                Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcPromptLabel", session), Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcPromptHelp", session),
                promptSelect, true));

        // Discovery (issuer reachable, valid endpoints) already runs as part of "Connect" — but
        // says nothing about whether clientId/clientSecret are actually correct, which
        // previously only surfaced the first time a real user tried to log in. "Test" runs
        // discovery UP FRONT plus a client-credentials probe against the token endpoint (see
        // OidcConnectivityTester), gating Connect behind it — same discipline as DbConfig/
        // CaptchaConfig's test-before-save.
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
        formContainer.add(new ButtonRow(buttonBlue, testButton, false));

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
                        promptSelect.getValue());
                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "oidc.connect",
                        "providerId=" + providerIdField.getValue() + ", issuer=" + issuerUrlField.getValue()
                                + ", prompt=" + promptSelect.getValue());
                new SnackBar("Connected \"" + providerIdField.getValue() + "\" " + Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcConnectedSuccess", session),
                        SnackBar.Type.SUCCESS).show();
            } catch (Exception e) {
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OidcDiscoveryFailed", session) + " " + e.getMessage(), SnackBar.Type.ERROR).show();
            }
        });
        formContainer.add(new ButtonRow(buttonBlue, connectButton, false));

        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    /**
     * Launches a real sign-in that stops before signing anybody in.
     * <p>
     * It leaves for the provider like an ordinary login, and comes back here instead of opening a
     * session — the only way to see what a provider truly sends, since nothing before the return
     * carries a single claim (see Oidc#buildOidcProbeUrl).
     */
    private Component probeLauncher(Rules rules, VaadinSession session) {
        FormComposant container = new FormComposant();
        container.add(rules.createTitle(translate("T10OidcProbeTitle", session)));
        container.add(rules.createRuleLabelLeft(translate("T10OidcProbeHelp", session)));

        Select<OidcProviderConfig> providerSelect = new Select<>();
        List<OidcProviderConfig> providers = Oidc.listOidcProviders(this.realmId);
        providerSelect.setItems(providers);
        providerSelect.setItemLabelGenerator(OidcProviderConfig::displayName);
        providerSelect.setValue(providers.getFirst());

        Button probeButton = new Button(translate("T10OidcProbeButton", session));
        probeButton.addClickListener(e -> {
            OidcProviderConfig target = providerSelect.getValue();
            if (target == null) {
                return;
            }
            String redirectUri = RequestOrigin.absoluteUrl("/oidc-callback")
                    + "?realmId=" + URLEncoder.encode(this.realmId, StandardCharsets.UTF_8)
                    + "&providerId=" + URLEncoder.encode(target.providerId(), StandardCharsets.UTF_8);
            try {
                String url = Oidc.buildOidcProbeUrl(this.realmId, target.providerId(), redirectUri, session);
                UI.getCurrent().getPage().setLocation(url);
            } catch (IllegalArgumentException refused) {
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            }
        });

        container.createMultiColumnRow(true,
                new SelectRow<>(translate("T10ProviderLabel", session), providerSelect, false),
                new ButtonRow(buttonBlue, probeButton, false));
        return container;
    }

    /** What the provider answered, and what T10 read in it. */
    private Component probeReport(OidcProbeResult probe, Rules rules, VaadinSession session) {
        FormComposant report = new FormComposant();
        report.add(rules.createTitle(translate("T10OidcProbeResultTitle", session) + " — " + probe.providerId()));

        if (!probe.succeeded()) {
            report.add(rules.createRuleLabelLeft(translate("T10OidcProbeFailed", session) + " " + probe.failure()));
            return report;
        }

        // The verdict first: it is the whole answer, and the claim lists below are the evidence.
        report.add(rules.createRuleLabelLeft(probe.verdict()));
        report.add(rules.createRuleGuideLine());
        report.add(rules.createRuleLabelLeft(translate("T10OidcProbeResolved", session)));
        report.add(rules.createRuleLabelLeft("• " + translate("T10Email", session) + " : "
                + orDash(probe.resolvedEmail()) + "   " + probe.emailClaimsTried()));
        report.add(rules.createRuleLabelLeft("• " + translate("T10OidcRequireEmailVerifiedLabel", session) + " : "
                + (probe.resolvedEmailVerified() == null ? "—" : probe.resolvedEmailVerified())
                + "   " + probe.emailVerifiedClaimsTried()));
        report.add(rules.createRuleLabelLeft("• " + translate("T10Username", session) + " : "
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
