package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.OidcSignIn;
import com.projectt48.vaadinUi.components.componentlist.ComponentList;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.widget.Widget;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class WidgetOidc extends Composite<VerticalLayout> {

    private final AppConfig appConfig;
    private final String realmId;
    /** One widget per provider, rendered from the provider itself (see providerWidget). */
    private final ComponentList<OidcProviderConfig> componentList;
    private boolean adminAction = false;
    private boolean connected = false;
    /** The providers whose secret the vault lost, as the last rendering found them. */
    private Set<String> lost = Set.of();
    private final FormComponent holder;

    public WidgetOidc(AppConfig realmConfig) {
        this(realmConfig, false, false);
    }

    /**
     * With its flags given at once: rendered once, rather than again by each setter.
     *
     * @param adminAction the providers' edit and delete actions (an administrator's screen)
     * @param connected the providers offered to sign in with
     */
    public WidgetOidc(AppConfig realmConfig, boolean adminAction, boolean connected) {
        this.adminAction = adminAction;
        this.connected = connected;
        this.appConfig = realmConfig;
        this.realmId = realmConfig.getRealmId();
        getContent().setPadding(false);
        getContent().setMargin(false);
        componentList = new ComponentList<>(ComponentList.Orientation.HORIZONTAL, this::providerWidget);

        // Always attached, shown when there is something to show: the flags set after construction
        // (adminAction) may list providers the first rendering left out — one whose secret is lost.
        holder = new FormComponent().add(componentList);
        getContent().add(holder);
        displayForm();
    }

    /** Re-renders every provider, with the actions the current flags allow. */
    private void displayForm() {
        List<OidcProviderConfig> oidc = getOidc(this.realmId);
        componentList.setItems(oidc);
        holder.setVisible(!oidc.isEmpty());
    }

    private Widget providerWidget(OidcProviderConfig providerConfig) {
        Widget item = new Widget(adminAction, connected);
        item.setTitle(lost.contains(providerConfig.providerId())
                ? providerConfig.displayName() + " — " + Prefs.translate(realmId, I18nName.account.getValue(), "T10OidcSecretLost", VaadinSession.getCurrent())
                : providerConfig.displayName());
        // vaadinUi ships these in English: the visitor's language comes from the realm's bundle.
        item.setActionText(Prefs.translate(realmId, I18nName.account.getValue(), "T10OidcSignIn", VaadinSession.getCurrent()));
        item.setModifyText(" " + Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonEdit", VaadinSession.getCurrent()));
        item.setDeleteText(" " + Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonDelete", VaadinSession.getCurrent()));
        if (adminAction) {
            item.setOnDelete(() -> {
                ConfirmDialog confirmDialog = new ConfirmDialog();
                confirmDialog.setHeader(Prefs.translate(realmId, I18nName.account.getValue(), "T10OidcDeleteConfirmTitle", VaadinSession.getCurrent()));
                confirmDialog.setText("\"" + providerConfig.displayName() + "\" — " + Prefs.translate(realmId, I18nName.account.getValue(), "T10OidcDeleteConfirmText", VaadinSession.getCurrent()));
                confirmDialog.setConfirmText(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonConfirm", VaadinSession.getCurrent()));
                confirmDialog.setCancelText(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonCancel", VaadinSession.getCurrent()));
                confirmDialog.setCancelable(true);
                confirmDialog.addConfirmListener(confirmEvent -> {
                    Oidc.unregisterOidcProvider(realmId, providerConfig.providerId());
                    AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "oidc.delete", "providerId=" + providerConfig.providerId());
                    displayForm();
                });
                confirmDialog.open();
            });
            item.setOnEdit(() -> {
                Popup pup = new Popup(false, RandomText.generate(Length.idShort));
                pup.add(new OidcConnector(appConfig, providerConfig, false, pup));
                pup.open();
                pup.setPopupStateListener(new Popup.PopupStateListener() {
                    @Override
                    public void onOpen() {

                    }

                    @Override
                    public void onCloseByButton() {
                        displayForm();
                    }

                    @Override
                    public void onClose() {
                        displayForm();
                    }
                });

            });
        } else {
            item.setOnDelete(() -> {
            });
            item.setOnEdit(() -> {
            });
        }
        if (connected) {
            item.setOnAction(() -> {
                // This browser already signed in through this provider: asked before leaving, since
                // the provider's own session would otherwise send the same person straight back.
                Optional<OidcSignIn> previous = Oidc.lastSignIn(realmId, VaadinSession.getCurrent())
                        .filter(signIn -> signIn.providerId().equals(providerConfig.providerId()));
                if (previous.isPresent()) {
                    askWhichAccount(providerConfig, previous.get());
                } else {
                    leaveFor(providerConfig, false);
                }
            });
        } else item.setOnAction(() -> {
        });
        return item;
    }

    /** « Continuer en tant que … » or « Autre compte ». */
    private void askWhichAccount(OidcProviderConfig providerConfig, OidcSignIn previous) {
        ConfirmDialog choice = new ConfirmDialog();
        choice.setHeader(providerConfig.displayName());
        choice.setText(translate("T10OidcContinueQuestion"));
        choice.setConfirmText(translate("T10OidcContinueAs").replace("{0}", previous.accountLabel()));
        choice.addConfirmListener(event -> leaveFor(providerConfig, false));
        choice.setRejectable(true);
        choice.setRejectText(translate("T10OidcAnotherAccount"));
        choice.addRejectListener(event -> leaveFor(providerConfig, true));
        choice.setCancelable(true);
        choice.setCancelText(translate("T10ButtonCancel"));
        choice.open();
    }

    /** @param anotherAccount the provider is asked to let the person choose the account */
    private void leaveFor(OidcProviderConfig providerConfig, boolean anotherAccount) {
        String authorizationUrl = Oidc.buildOidcAuthorizationUrl(realmId, providerConfig.providerId(),
                callbackUri(realmId, providerConfig.providerId()), VaadinSession.getCurrent(), anotherAccount);
        UI.getCurrent().getPage().setLocation(authorizationUrl);
    }

    /**
     * Where the provider sends the browser back for this realm and provider — the address to declare
     * at the provider (OidcCallbackServlet).
     */
    public static String callbackUri(String realmId, String providerId) {
        return RequestOrigin.absoluteUrl("/oidc-callback")
                + "?realmId=" + URLEncoder.encode(realmId, StandardCharsets.UTF_8)
                + "&providerId=" + URLEncoder.encode(providerId, StandardCharsets.UTF_8);
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, VaadinSession.getCurrent());
    }

    public void adminAction(boolean adminAction) {
        this.adminAction = adminAction;
        displayForm();
    }

    public void connect(boolean connected) {
        this.connected = connected;
        displayForm();
    }

    private List<OidcProviderConfig> getOidc(String realmId) {
        if (realmId == null || realmId.isEmpty()) return Collections.emptyList();
        // A provider whose secret the vault lost signs nobody in: offered to the administrator only,
        // to enter it again.
        lost = adminAction ? Oidc.lostSecretProviders(realmId) : Set.of();
        List<OidcProviderConfig> providers = adminAction ? Oidc.listOidcProviders(realmId)
                : Oidc.listUsableOidcProviders(realmId);
        if (providers.isEmpty()) {
            return Collections.emptyList();
        }
        return providers;
    }
}
