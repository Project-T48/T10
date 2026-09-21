package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.AnchorRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextAreaRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.projectt48.T10.functions.PreferenceByContext.isDarkTheme;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;

/**
 * Displays and exports recovery keys.
 */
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

        FormComposant formContainer = new FormComposant();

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
        formContainer.add(new TextAreaRow(null, area, false));

        String fileContent = String.join("\r\n", this.keysUser);
        byte[] fileBytes = fileContent.getBytes(StandardCharsets.UTF_8);
        DownloadHandler txtHander = DownloadHandler.fromInputStream(event ->
                new DownloadResponse(
                        new ByteArrayInputStream(fileBytes),
                        this.idRealm + "-key.txt",
                        "text/plain",
                        fileBytes.length
                ));
        Anchor downloadLink = new Anchor(txtHander, "");
        downloadLink.getElement().setAttribute("download", true);

        Button downloadButton = new Button(Prefs.translate(this.idRealm, I18nName.account.getValue(), "T10KeyButtonDownload", VaadinSession.getCurrent()), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(new ButtonRow(buttonBlue, downloadButton, false));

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
                    new AnchorRow(downloadLink, true),
                    new ButtonRow(buttonGreen, copyButton, true));
        } else {
            // Shown as a step of a panel rather than in a popup (see loginView): the title and the
            // two buttons have nowhere else to go, and they are not decoration — keys nobody can
            // copy or download are keys nobody keeps.
            ruleCenter.createRuleCenter(cardParticularDev);
            formContainer.add(new AnchorRow(downloadLink, true));
            formContainer.add(new ButtonRow(buttonGreen, copyButton, true));
        }

        ruleCenter.createRuleCenter(formContainer);
        getContent().add(ruleCenter);
    }
}
