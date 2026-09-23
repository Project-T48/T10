package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.vaadinUi.vaadinComposant.composantlist.ComposantList;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.widget.Widget;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.util.Collections;
import java.util.List;

public class WidgetOidc extends Composite<VerticalLayout> {

    private final AppConfig appConfig;
    private final String realmId;
    private final ComposantList composantList;
    private boolean adminAction = false;
    private boolean connected = false;

    public WidgetOidc(AppConfig realmConfig) {
        this.appConfig = realmConfig;
        this.realmId = realmConfig.getRealmId();
        getContent().setPadding(false);
        getContent().setMargin(false);
        composantList = new ComposantList();

        displayForm();
        if (composantList.isVisible()) getContent().add(new FormComposant().add(composantList));
    }

    private void displayForm() {
        composantList.clear();
        composantList.setVisible(false);

        List<OidcProviderConfig> oidc = getOidc(this.realmId);
        if (!oidc.isEmpty()) {
            for (OidcProviderConfig providerConfig : oidc) {
                Widget item = new Widget(adminAction, connected);
                item.setTitle(providerConfig.displayName());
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
                        String redirectUri = RequestOrigin.absoluteUrl("/oidc-callback")
                                + "?realmId=" + java.net.URLEncoder.encode(this.realmId, java.nio.charset.StandardCharsets.UTF_8)
                                + "&providerId=" + java.net.URLEncoder.encode(providerConfig.providerId(), java.nio.charset.StandardCharsets.UTF_8);
                        String authorizationUrl = Oidc.buildOidcAuthorizationUrl(
                                realmId, providerConfig.providerId(), redirectUri, VaadinSession.getCurrent());
                        UI.getCurrent().getPage().setLocation(authorizationUrl);
                    });
                } else item.setOnAction(() -> {
                });
                composantList.add(item);
            }
            composantList.setVisible(true);
        }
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
        List<OidcProviderConfig> providers = Oidc.listOidcProviders(realmId);
        if (providers.isEmpty()) {
            return Collections.emptyList();
        }
        return providers;
    }
}
