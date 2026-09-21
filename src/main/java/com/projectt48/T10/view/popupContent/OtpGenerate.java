package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.api.Otp;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.casefield.CaseField;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.OtpFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Image;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;
import jakarta.annotation.Nonnull;

import java.io.ByteArrayInputStream;

public class OtpGenerate extends Composite<VerticalLayout> {

    private final String realmId;
    private final String secret;
    private final String username;
    private final SubmitButton submitButton;
    private final Popup popup;
    /** The title this step puts in the popup's header. */
    private Component header;

    public OtpGenerate(AppConfig realmConfig, @Nonnull String username, @Nonnull SubmitButton submitButton, Popup popup) {
        this.realmId = realmConfig.getRealmId();
        this.username = username;
        this.submitButton = submitButton;
        this.popup = popup;

        this.secret = Otp.generateNewOtpSecret();

        init();
    }

    private void init() {
        FormComposant formContainer = new FormComposant();
        Rules ruleCenter = new Rules();

        byte[] qrCodeBytes = Otp.generateOtpQrCode(realmId, this.username, this.secret);

        DownloadHandler qrHandler = DownloadHandler.fromInputStream(event ->
                new DownloadResponse(
                        new ByteArrayInputStream(qrCodeBytes),
                        "T10otp.png",
                        "image/png",
                        qrCodeBytes.length
                ));

        Image qrCodeComponent = new Image(qrHandler,
                Prefs.translate(this.realmId, I18nName.account.getValue(), "T10OtpQrAltText", VaadinSession.getCurrent()));
        qrCodeComponent.setWidth("250px");
        qrCodeComponent.setHeight("250px");

        CaseField opt = new CaseField(6, 1, false);
        opt.focus();
        opt.onComplete(value -> {
            if (Otp.verifyTemporaryOtp(this.secret, value)) {
                if (this.submitButton != null) {
                    this.submitButton.submit(this.secret);
                }
            } else {
                opt.clearAndFocus();
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarAccountOtpNotValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
            }
        });

        formContainer.createMultiColumnRow(
                false,
                qrCodeComponent,
                new OtpFieldRow(null, opt, true));

        Div cardParticularDev = new CardContainer().createCardParticularDev();
        cardParticularDev.setText(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpTitle", VaadinSession.getCurrent()));

        this.header = new Rules().createRuleCenter(cardParticularDev);
        if (this.popup != null) {
            popup.addHeader(this.header);
        } else {
            // Shown as a step of a panel rather than in a popup (see loginView): its title belongs
            // to it, since there is no popup header to lend one.
            ruleCenter.createRuleCenter(cardParticularDev);
        }
        ruleCenter.createRuleCenter(formContainer);
        getContent().add(ruleCenter);
    }

    /**
     * Takes this step out of its popup, header title included. The popup goes on with what follows —
     * the rescue keys after an account creation — which brings its own title: removing only the
     * content left both titles stacked in the header.
     */
    public void removeFromPopup() {
        if (this.popup == null) {
            return;
        }
        popup.remove(this);
        header.removeFromParent();
    }

    @FunctionalInterface
    public interface SubmitButton {
        void submit(String secret);
    }
}
