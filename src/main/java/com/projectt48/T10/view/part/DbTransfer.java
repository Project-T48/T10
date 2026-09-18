package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ExportRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ImportRow;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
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

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * Admin screen for backing up T10's data and migrating it between engines: an H2 dump (schema + data,
 * a backup restored with H2's own tools) and a data export any T10 database imports back.
 * <p>
 * Both exports are generated into a temporary file, streamed to the browser, then deleted — the
 * dump contains every account, encrypted secret and vault key in the installation, so it has no
 * business lingering on the server after the download.
 * <p>
 * What each engine allows: the H2 dump on any H2 (read back from the database itself, see
 * DatabaseTransferService#exportH2Script), the data export and its import on every engine.
 * <p>
 * The import reads a data export and nothing else — no SQL from the file runs
 * (DatabaseTransferService#importData). It is gated behind a confirmation dialog all the same: it
 * writes into the live database.
 */
public class DbTransfer extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;

    public DbTransfer(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferTitle")));

        boolean isH2 = !AppContext.get().getDbManager().isPostgreSql();

        // ===== Exports =====
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferExportTitle")));

        formContainer.add(ExportRow.builder(ButtonClass.buttonGreen, translate("T10DataBaseTransferExportH2"),
                        DownloadHandler.fromInputStream(event -> export("t10-export-h2.sql",
                                target -> AppContext.get().getDatabaseTransferService().exportH2Script(target))))
                .horizontal(true)
                .available(isH2, "T10DataBaseTransferH2Only").build());

        // Every engine: the export reads with plain JDBC, and on PostgreSQL it is a data dump in its own
        // right. It used to be offered on H2 only.
        formContainer.add(ExportRow.builder(buttonBlue, translate("T10DataBaseTransferExportPostgres"),
                        DownloadHandler.fromInputStream(event -> export("t10-export-postgres.sql",
                                target -> AppContext.get().getDatabaseTransferService().exportPostgresData(target))))
                .available(true, null).horizontal(true).build());


        formContainer.add(new Rules().createRuleGuideLine());

        // ===== Import =====
        // Every engine: the file is parsed and replayed as parameterised inserts, where RUNSCRIPT could only
        // read files on an H2 in this JVM — and ran whatever SQL they held.
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferImportTitle")));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseTransferImportWarning")));
        formContainer.add(ImportRow.builder(new String[]{".sql", "application/sql", "text/plain"},
                        (file, fileName) -> {
                            if (file != null) {
                                Path uploaded = file.toPath();
                                int rows = AppContext.get().getDatabaseTransferService().importData(uploaded);
                                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.import",
                                        "fichier=" + fileName + ", lignes=" + rows);

                            }
                        })
                .confirm(
                        translate("T10DataBaseTransferImportConfirmTitle"),
                        translate("T10DataBaseTransferImportConfirmText"),
                        translate("T10ButtonConfirm"),
                        translate("T10ButtonCancel"))
                .messages(
                        translate("T10DataBaseTransferImportDone"),
                        translate("T10DataBaseTransferImportFailed"),
                        null)
                .horizontal(true).build());

        getContent().add(formContainer);
    }

    /**
     * One export as a download: written into a temporary file, read back, and the file deleted whatever
     * happens — the dump holds every secret in the installation.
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
