package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.vaadinUi.components.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.AnchorRow;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.TextAreaRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.icon.Icon;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;
import jakarta.annotation.Nullable;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.projectt48.T10.functions.PreferenceByContext.isDarkTheme;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGreen;

/** Displays and exports recovery keys. */
public class DisplaySecureKey extends Composite<VerticalLayout> {

    private final List<String> keysUser;
    private final String idRealm;
    private final Popup popup;

    public DisplaySecureKey(String idRealm, List<String> keysUser , Popup popup) {
        this.popup = popup;
        boolean darkTheme = isDarkTheme(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()));
        this.idRealm = idRealm;
        this.keysUser = keysUser;
        init();
    }

    private void init() {
        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComponent formContainer = new FormComponent();

        Rules ruleCenter = new Rules();

        StringBuilder areaBuilder = new StringBuilder();
        for (String key : this.keysUser) {
            areaBuilder.append(key).append("\n");
        }
        TextArea area = new TextArea();
        area.setValue(areaBuilder.toString());
        area.setWidthFull();
        area.setReadOnly(true);
        area.setMaxRows(this.keysUser.size());
        formContainer.add(new TextAreaRow(null, area));

        String fileContent = String.join("\r\n", this.keysUser);
        byte[] fileBytes = fileContent.getBytes(StandardCharsets.UTF_8);
        String downloadName = fileName(this.idRealm, Accounts.getCurrentUser(this.idRealm,
                        VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()))
                .map(PublicUserInfo::username).orElse(null));
        DownloadHandler txtHander = DownloadHandler.fromInputStream(event ->
                new DownloadResponse(
                        new ByteArrayInputStream(fileBytes),
                        downloadName,
                        "text/plain",
                        fileBytes.length
                ));
        Anchor downloadLink = new Anchor(txtHander, "");
        downloadLink.getElement().setAttribute("download", true);

        Button downloadButton = new Button(Prefs.translate(this.idRealm, I18nName.account.getValue(), "T10KeyButtonDownload", VaadinSession.getCurrent()), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(new ButtonRow(buttonBlue, downloadButton));

        Button copyButton = new Button(Prefs.translate(this.idRealm, I18nName.account.getValue(), "T10KeyButtonCopy", VaadinSession.getCurrent()), new Icon(VaadinIcon.COPY));
        copyButton.addClickListener(e -> {
            UI.getCurrent().getPage().executeJs("navigator.clipboard.writeText($0)", fileContent);
            new SnackBar(Prefs.translate(this.idRealm, I18nName.account.getValue(), "T10SnackbarAccountKeyCopy", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
        });

        Div cardParticularDev = new CardContainer().createCardParticularDev();
        cardParticularDev.setText(Prefs.translate(this.idRealm, I18nName.account.getValue(), "T10KeyResetTitle", VaadinSession.getCurrent()));

        if (this.popup != null) {
            popup.addHeader(new Rules().createRuleCenter(cardParticularDev));
            popup.addFooter(
                    new AnchorRow(downloadLink),
                    new ButtonRow(buttonGreen, copyButton));
        } else {
            // Shown as a step of a panel rather than in a popup (see LoginView): the title and the
            // two buttons have nowhere else to go, and they are not decoration
            ruleCenter.createRuleCenter(cardParticularDev);
            formContainer.add(new AnchorRow(downloadLink));
            formContainer.add(new ButtonRow(buttonGreen, copyButton));
        }

        ruleCenter.createRuleCenter(formContainer);
        getContent().add(ruleCenter);
    }

    /**
     * The downloaded file's name: realm and account, so that the keys of two accounts on one realm
     * don't overwrite each other in the downloads folder. Anything a file system could read as a
     * path or refuse becomes '_'.
     */
    static String fileName(String realmId, @Nullable String username) {
        String owner = username == null || username.isBlank()
                ? ""
                : "-" + username.strip().replaceAll("[^\\p{L}\\p{N}._-]", "_");
        return realmId + owner + "-key.txt";
    }
}
