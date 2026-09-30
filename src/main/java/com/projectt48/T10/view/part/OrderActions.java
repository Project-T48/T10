package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.view.Landing;
import com.projectt48.T10.api.Rgpd;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.AnchorRow;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.CheckboxGroupRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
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
import java.util.Locale;
import java.util.Optional;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * Carrying out an order this session may carry out — shared by the account page and the window
 * opened at the connection (ReadyOrdersPopup).
 */
public final class OrderActions {

    private OrderActions() {
    }

    /** The categories and format are chosen when the export is collected, not when it is asked. */
    public static Component export(String realmId, Runnable afterCollect) {
        FormComponent exportPart = new FormComponent();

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
        Button downloadButton = new Button(translate(realmId, "T10RgpdExportDownloadButton"), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(downloadButton);
        downloadLink.setVisible(false);

        Button collect = new Button(translate(realmId, "T10RgpdExportCollectButton"));
        // An empty selection means everything (RgpdService): the button waits for a choice rather
        // than export what nobody ticked.
        categoryGroup.addValueChangeListener(change -> collect.setEnabled(!change.getValue().isEmpty()));
        collect.addClickListener(event -> {
            ExportFormat format = selectFormat.getValue();
            Optional<String> fileContent = Rgpd.export(format, realmId,
                    categoryGroup.getValue(), VaadinSession.getCurrent());
            if (fileContent.isEmpty()) {
                new SnackBar(translate(realmId, "T10OrderRefusedByApp"), SnackBar.Type.ERROR).show();
                return;
            }
            byte[] fileBytes = fileContent.get().getBytes(StandardCharsets.UTF_8);
            String fileName = "T10-rgpd." + format.name().toLowerCase(Locale.ROOT);
            // Withdrawn once the file has been sent, not at the click: the click reaches the server
            // before the browser's request for the file, which then found nothing left (404). And
            // only where push takes the change to the browser: without it the link would stay on
            // screen with nothing behind it, and a second click would fail.
            DownloadHandler fileHandler = DownloadHandler.fromInputStream(e ->
                            new DownloadResponse(new ByteArrayInputStream(fileBytes), fileName, "text/plain",
                                    fileBytes.length))
                    .whenComplete(sent -> exportPart.getUI()
                            .filter(ui -> sent && ui.getPushConfiguration().getPushMode().isEnabled())
                            .ifPresent(ui -> exportPart.setVisible(false)));
            new SnackBar(translate(realmId, "T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            // Carried out: the file stays offered until it is downloaded.
            afterCollect.run();
            exportPart.setVisible(true);
            downloadLink.setHref(fileHandler);
            downloadLink.setVisible(true);
            // What the file holds is settled: the choices shown are the ones it was made with.
            categoryGroup.setReadOnly(true);
            selectFormat.setReadOnly(true);
            collect.setEnabled(false);
        });

        exportPart.add(new CheckboxGroupRow<>(translate(realmId, "T10RgpdCategoriesLabel"), categoryGroup));
        exportPart.createMultiColumnRow(new SelectRow<>(null, selectFormat),
                new ButtonRow(buttonGreen, collect),
                new AnchorRow(downloadLink));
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
            // The load also takes down the window this button may sit in (ReadyOrdersPopup).
            new SnackBar(translate(realmId, "T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            Landing.goAfterSnackbar();
        });
        return new ButtonRow(buttonRed, confirm);
    }

    static String translate(String realmId, String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, VaadinSession.getCurrent());
    }
}
