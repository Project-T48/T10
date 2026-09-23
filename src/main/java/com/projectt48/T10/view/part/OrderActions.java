package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Rgpd;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.AnchorRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.CheckboxGroupRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.CheckboxGroup;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonRed;

/**
 * Carrying out an order this session may carry out — shared by the account page and the window
 * opened at the connection (ReadyOrdersPopup).
 */
public final class OrderActions {

    private OrderActions() {
    }

    /** The categories and format are chosen when the export is collected, not when it is asked. */
    public static Component export(String realmId, Runnable afterCollect) {
        FormComposant exportPart = new FormComposant();

        // BRUT is not a document format, and PROPERTIES (new in modelUnify 3.0.0) flattens nested
        // structures into dotted keys: neither renders a GDPR export faithfully.
        List<ExportFormat> exportFormats = new ArrayList<>(List.of(ExportFormat.values()));
        exportFormats.remove(ExportFormat.BRUT);
        exportFormats.remove(ExportFormat.PROPERTIES);
        Select<ExportFormat> selectFormat = new Select<>();
        selectFormat.setItems(exportFormats);
        selectFormat.setItemLabelGenerator(Enum::name);
        selectFormat.setValue(ExportFormat.JSON);

        // Everything ticked by default: the complete export stays the path of least effort, and
        // narrowing is the deliberate act
        CheckboxGroup<RgpdCategory> categoryGroup = new CheckboxGroup<>();
        categoryGroup.setItems(RgpdCategory.values());
        categoryGroup.setItemLabelGenerator(category -> translate(realmId, category.getLabelKey()));
        categoryGroup.setValue(RgpdCategory.all());

        Anchor downloadLink = new Anchor();
        downloadLink.getElement().setAttribute("download", true);
        Button downloadButton = new Button(translate(realmId, "T10KeyButtonDownload"), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(downloadButton);
        downloadLink.setVisible(false);
        downloadButton.addClickListener(v -> {
            downloadLink.removeHref();
            exportPart.setVisible(false);
        });

        Button collect = new Button(translate(realmId, "T10RgpdExportCollectButton"));
        collect.addClickListener(event -> {
            Optional<String> fileContent = Rgpd.export(selectFormat.getValue(), realmId,
                    categoryGroup.getValue(), VaadinSession.getCurrent());
            if (fileContent.isEmpty()) {
                new SnackBar(translate(realmId, "T10OrderRefusedByApp"), SnackBar.Type.ERROR).show();
                return;
            }
            byte[] fileBytes = fileContent.get().getBytes(StandardCharsets.UTF_8);
            DownloadHandler txtHandler = DownloadHandler.fromInputStream(e ->
                    new DownloadResponse(
                            new ByteArrayInputStream(fileBytes),
                            "T10-rgpd." + selectFormat.getValue().name().toLowerCase(),
                            "text/plain",
                            fileBytes.length
                    ));
            new SnackBar(translate(realmId, "T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            // Carried out: the file stays offered until it is downloaded.
            afterCollect.run();
            exportPart.setVisible(true);
            downloadLink.setHref(txtHandler);
            downloadLink.setVisible(true);
            collect.setEnabled(false);
        });

        exportPart.add(new CheckboxGroupRow<>(translate(realmId, "T10RgpdCategoriesLabel"), categoryGroup, false));
        exportPart.createMultiColumnRow(true, new SelectRow<>(null, selectFormat, false),
                new ButtonRow(buttonGreen, collect, false),
                new AnchorRow(downloadLink, false));
        return exportPart;
    }

    /** Confirms an erasure: the application first, then T10, then the landing page. */
    public static Component confirmErasure(String realmId, PendingOrderType type) {
        Button confirm = new Button(translate(realmId, "T10DeleteConfirmButton"));
        confirm.addClickListener(e -> {
            boolean erased = type == PendingOrderType.eraseIdentity
                    ? Rgpd.eraseIdentity(realmId, VaadinSession.getCurrent())
                    : Rgpd.eraseAccount(realmId, VaadinSession.getCurrent());
            if (!erased) {
                new SnackBar(translate(realmId, "T10OrderRefusedByApp"), SnackBar.Type.ERROR).show();
                return;
            }
            // A full load, not navigate("/"): "/" is a path and may be no route, and the load also
            // takes down the window this button may sit in (ReadyOrdersPopup).
            new SnackBar(translate(realmId, "T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            String landing = Realms.defaultLandingPath();
            UI.getCurrent().getPage().executeJs("setTimeout(() => window.location.assign($0), 1500)",
                    landing.isEmpty() ? "./" : landing);
        });
        return new ButtonRow(buttonRed, confirm, false);
    }

    static String translate(String realmId, String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, VaadinSession.getCurrent());
    }
}
