package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.form.ButtonClass;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ExportRow;
import com.projectt48.vaadinUi.components.form.row.ImportRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.HttpStatusCode;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * Admin screen for backing up T10's data and migrating it between engines: an H2 dump (schema +
 * data, a backup restored with H2's own tools) and a data export any T10 database imports back.
 */
public class DbTransfer extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;

    public DbTransfer(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent();

        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferTitle")));
        // The coffre has no block here: its hashes and keys leave only through its own server's
        // backups, never as a file downloaded from a screen (docs/PLAN-TROIS-BASES.md).
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseTransferVaultNotExported")));

        storeBlock(formContainer, T10Databases.COMPTES, "T10DataBaseTransferStoreComptes");
        formContainer.add(new Rules().createRuleGuideLine());
        storeBlock(formContainer, T10Databases.CONFIGURATION, "T10DataBaseTransferStoreConfiguration");

        getContent().add(formContainer);
    }

    /** Export and import of one database, its own tables only. */
    private void storeBlock(FormComponent formContainer, DbStore store, String titleKey) {
        DatabaseTransferService transfer = AppContext.get().getDatabaseTransferService(store);
        boolean isH2 = !AppContext.get().getDatabases().get(store).isPostgreSql();
        formContainer.add(new Rules().createTitle(translate(titleKey)));

        // ===== Exports =====
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferExportTitle")));

        formContainer.add(ExportRow.builder(ButtonClass.buttonGreen, translate("T10DataBaseTransferExportH2"),
                        DownloadHandler.fromInputStream(event -> export("t10-" + store.name() + "-export-h2.sql",
                                transfer::exportH2Script)))
                .available(isH2, translate("T10DataBaseTransferH2Only")).build());

        // Every engine: the export reads with plain JDBC, and on PostgreSQL it is a data dump in
        // its own right.
        formContainer.add(ExportRow.builder(buttonBlue, translate("T10DataBaseTransferExportPostgres"),
                        DownloadHandler.fromInputStream(event -> export("t10-" + store.name() + "-export-postgres.sql",
                                transfer::exportPostgresData)))
                .available(true, null).build());

        // ===== Import =====
        // Every engine: the file is parsed and replayed as parameterised inserts, where RUNSCRIPT
        // could only read files on an H2 in this JVM
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferImportTitle")));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseTransferImportWarning")));
        // By its extension only: Vaadin wants the extension AND one of the MIME types when both are
        // listed, and the browser sends the type the system registered for the file — none for .sql
        // on most Windows machines, hence application/octet-stream, and every export of this screen
        // was refused ("Upload forbidden"). The content is parsed and checked anyway.
        formContainer.add(ImportRow.builder(new String[]{".sql"},
                        (file, fileName) -> {
                            if (file != null) {
                                Path uploaded = file.toPath();
                                int rows = transfer.importData(uploaded);
                                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.import",
                                        "base=" + store.name() + ", fichier=" + fileName + ", lignes=" + rows);

                            }
                        })
                // Said beside the button and drawn on it: the row gives its button no text of its
                // own, and an empty button does not read as one.
                .label(translate("T10DataBaseTransferImportFile"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "upload"))
                .confirm(
                        translate("T10DataBaseTransferImportConfirmTitle"),
                        translate("T10DataBaseTransferImportConfirmText"),
                        translate("T10ButtonConfirm"),
                        translate("T10ButtonCancel"))
                .messages(
                        translate("T10DataBaseTransferImportDone"),
                        translate("T10DataBaseTransferImportFailed"),
                        null).build());
    }

    /**
     * One export as a download: written into a temporary file, read back, and the file deleted
     * whatever happens — the dump holds every secret in the installation.
     */
    private DownloadResponse export(String fileName, Consumer<Path> exporter) {
        String adminIdUser = AdminAuditLogger.currentAdminIdUser();
        Path temp = null;
        try {
            temp = Files.createTempFile("t10-export", ".sql");
            exporter.accept(temp);
            byte[] content = Files.readAllBytes(temp);

            AdminAuditLogger.log(adminIdUser, realmId, "db.export",
                    "fichier=" + fileName + " ,octets=" + content.length);
            return new DownloadResponse(new ByteArrayInputStream(content), fileName,
                    "application/sql", content.length);
        } catch (IOException | RuntimeException e) {
            LogAPI.error("DbTransfer", "[T10] Échec de l'export " + fileName + " : " + e);
            return DownloadResponse.error(HttpStatusCode.INTERNAL_SERVER_ERROR, e.getMessage());
        } finally {
            // The dump holds every secret in the installation: never leave it on disk.
            deleteQuietly(temp);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }

}
