package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.DatabaseType;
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

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * Admin screen for backing up T10's data and migrating it between engines: an H2 dump (schema +
 * data, restorable here) and a PostgreSQL data export for moving an installation onto PostgreSQL.
 * <p>
 * Both exports are generated into a temporary file, streamed to the browser, then deleted — the
 * dump contains every account, encrypted secret and vault key in the installation, so it has no
 * business lingering on the server after the download.
 * <p>
 * The import is gated behind a confirmation dialog: it replays statements into the live database
 * and is not a reset (see DatabaseTransferService#importH2Script), so it is the one action here
 * that can leave the installation in a half-applied state.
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

        boolean isH2 = AppContext.get().getDbManager().getConfig().type() != DatabaseType.POSTGRESQL_REMOTE;

        // ===== Exports =====
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferExportTitle")));

        formContainer.add(ExportRow.builder(ButtonClass.buttonGreen, translate("T10DataBaseTransferExportH2")
                        , DownloadHandler.fromInputStream(event -> {
                            String adminIdUser = AdminAuditLogger.currentAdminIdUser();
                            String postgresH2 = "t10-export-h2.sql";

                            Path temp = null;
                            try {
                                temp = Files.createTempFile("t10-export-h2", ".sql");
                                // H2's SCRIPT TO refuses to write through an existing empty file on some
                                // platforms; hand it a path it can create itself.
                                Files.deleteIfExists(temp);

                                AppContext.get().getDatabaseTransferService().exportH2Script(temp);
                                byte[] content = Files.readAllBytes(temp);

                                AdminAuditLogger.log(adminIdUser, realmId, "db.export",
                                        "fichier=" + postgresH2 + " ,octets=" + content.length);
                                return new DownloadResponse(new ByteArrayInputStream(content), postgresH2,
                                        "application/sql", content.length);
                            } catch (IOException | RuntimeException e) {
                                LogAPI.error("DbTransfer", "[T10] Échec de l'export " + postgresH2 + " : " + e);
                                return DownloadResponse.error(HttpStatusCode.INTERNAL_SERVER_ERROR, e.getMessage());
                            } finally {
                                // The dump holds every secret in the installation: never leave it on disk.
                                deleteQuietly(temp);
                            }
                        })).horizontal(true)
                .available(isH2, "T10DataBaseTransferH2Only").build());

        formContainer.add(ExportRow.builder(buttonBlue, translate("T10DataBaseTransferExportPostgres"),
                DownloadHandler.fromInputStream(event -> {
                    String adminIdUser = AdminAuditLogger.currentAdminIdUser();
                    String postgresSql = "t10-export-postgres.sql";

                    Path temp = null;
                    try {
                        temp = Files.createTempFile("t10-export-postgres", ".sql");
                        // H2's SCRIPT TO refuses to write through an existing empty file on some
                        // platforms; hand it a path it can create itself.
                        Files.deleteIfExists(temp);

                        AppContext.get().getDatabaseTransferService().exportPostgresData(temp);
                        byte[] content = Files.readAllBytes(temp);

                        AdminAuditLogger.log(adminIdUser, realmId, "db.export",
                                "fichier=" + postgresSql + " ,octets=" + content.length);
                        return new DownloadResponse(new ByteArrayInputStream(content), postgresSql,
                                "application/sql", content.length);
                    } catch (IOException | RuntimeException e) {
                        LogAPI.error("DbTransfer", "[T10] Échec de l'export " + postgresSql + " : " + e);
                        return DownloadResponse.error(HttpStatusCode.INTERNAL_SERVER_ERROR, e.getMessage());
                    } finally {
                        // The dump holds every secret in the installation: never leave it on disk.
                        deleteQuietly(temp);
                    }
                })).available(isH2, null).horizontal(true).build());


        formContainer.add(new Rules().createRuleGuideLine());

        // ===== Import =====
        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferImportTitle")));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseTransferImportWarning")));
        formContainer.add(ImportRow.builder(new String[]{".sql", "application/sql", "text/plain"},
                        (file, fileName) -> {
                            if (file != null) {
                                Path uploaded = file.toPath();
                                AppContext.get().getDatabaseTransferService().importH2Script(uploaded);
                                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.import",
                                        "fichier=" + fileName);

                            }
                        })
                .confirm(
                        translate("T10DataBaseTransferImportConfirmTitle"),
                        translate("T10DataBaseTransferImportConfirmText"),
                        translate("T10ButtonConfirm"),
                        translate("T10ButtonCancel"))
                .enabled(true)
                .messages(
                        translate("T10DataBaseTransferImportDone"),
                        translate("T10DataBaseTransferImportFailed"),
                        null)
                .horizontal(true).build());

        getContent().add(formContainer);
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

