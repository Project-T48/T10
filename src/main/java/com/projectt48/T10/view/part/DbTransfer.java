package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.LockedExport;
import com.projectt48.T10.db.PendingRestore;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.view.popupContent.EnterRescueKeyForOperation;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.form.ButtonClass;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.ExportRow;
import com.projectt48.vaadinUi.components.form.row.ImportRow;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.HttpStatusCode;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/**
 * Admin screen for backing up T10's three databases and restoring them (docs/PLAN-TROIS-BASES.md,
 * step 6).
 * <ul>
 *   <li>Accounts and configuration: an H2 dump (a backup restored with H2's own tools) and a data
 *   export.</li>
 *   <li>The coffre: its data export only, locked by a passphrase, after a rescue key.</li>
 *   <li>A restore: the three exports deposited here, each database replaced by its own at the next
 *   start (PendingRestore).</li>
 * </ul>
 */
public class DbTransfer extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;
    private final Span restoreStatus = new Span();

    public DbTransfer(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent();

        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferTitle")));

        exportBlock(formContainer, T10Databases.COMPTES);
        formContainer.add(new Rules().createRuleGuideLine());
        exportBlock(formContainer, T10Databases.CONFIGURATION);
        formContainer.add(new Rules().createRuleGuideLine());
        vaultExportBlock(formContainer);
        formContainer.add(new Rules().createRuleGuideLine());
        restoreBlock(formContainer);

        getContent().add(formContainer);
    }

    /** Exports of the accounts or the configuration, its own tables only. */
    private void exportBlock(FormComponent formContainer, DbStore store) {
        DatabaseTransferService transfer = AppContext.get().getDatabaseTransferService(store);
        boolean isH2 = !AppContext.get().getDatabases().get(store).isPostgreSql();
        formContainer.add(new Rules().createTitle(translate(DbConfigPanel.labelKey(store))));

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
    }

    /**
     * The coffre's export: a rescue key, then a passphrase under the realm's password rule, which
     * locks the file — no H2 dump, which would leave it in clear.
     */
    private void vaultExportBlock(FormComponent formContainer) {
        formContainer.add(new Rules().createTitle(translate(DbConfigPanel.labelKey(T10Databases.COFFRE))));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseVaultExportHelp")));
        Button exportButton = new Button(translate("T10DataBaseVaultExport"),
                event -> askKeyThen(this::askExportPassphrase));
        formContainer.add(new ButtonRow(buttonBlue, exportButton));
    }

    private void askExportPassphrase(String key) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        form.add(new Rules().createRuleLabelLeft(translate("T10DataBaseVaultExportHelp")));

        // The realm's password rule, as for an account's password
        PasswordConfirmationRow passphraseRow = PasswordEntry.create(realmId, session);
        form.add(passphraseRow);
        String[] passphrase = new String[1];
        Binder<String[]> binder = new Binder<>();
        binder.forField(passphraseRow)
                .asRequired(translate("T10ErrorPasswordRequired"))
                .withValidator(value -> Accounts.isPasswordValid(realmId, value),
                        Accounts.getPasswordRequirements(realmId, session))
                .bind(holder -> holder[0], (holder, value) -> holder[0] = value);
        binder.readBean(passphrase);

        Button lockButton = new Button(translate("T10DataBaseVaultPrepare"));
        lockButton.addClickListener(event -> {
            if (!binder.writeBeanIfValid(passphrase)) {
                new SnackBar(translate("T10SnackbarFormInvalid"), SnackBar.Type.ERROR).show();
                return;
            }
            if (!consumeKey(key)) {
                popup.close();
                return;
            }
            byte[] locked;
            try {
                locked = LockedExport.of(AppContext.get().getDatabaseTransferService(T10Databases.COFFRE),
                        passphrase[0].toCharArray());
            } catch (RuntimeException e) {
                LogAPI.error("DbTransfer", "[T10] Échec de l'export du coffre : " + e.getMessage(), e);
                new SnackBar(translate("T10DataBaseVaultExportFailed"), SnackBar.Type.ERROR).show();
                popup.close();
                return;
            } finally {
                passphrase[0] = null;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.export",
                    "base=coffre, verrouillé, octets=" + locked.length);
            String fileName = LockedExport.fileName(T10Databases.COFFRE);
            form.clear();
            form.add(new Rules().createRuleLabelLeft(translate("T10DataBaseVaultReady")));
            form.add(ExportRow.builder(buttonBlue, translate("T10DataBaseVaultDownload"),
                            DownloadHandler.fromInputStream(download -> new DownloadResponse(
                                    new ByteArrayInputStream(locked), fileName, "application/octet-stream", locked.length)))
                    .available(true, null).build());
            form.add(new ButtonRow(buttonGrey, new Button(translate("T10ButtonClose"), close -> popup.close())));
        });
        form.add(new ButtonRow(buttonBlue, lockButton));
        form.add(new ButtonRow(buttonGrey, new Button(translate("T10ButtonCancel"), cancel -> popup.close())));
        popup.add(form);
        popup.open();
    }

    /**
     * The restore: the three exports deposited, each checked as its database's, then applied
     * together at the next start.
     */
    private void restoreBlock(FormComponent formContainer) {
        formContainer.add(new Rules().createTitle(translate("T10DataBaseRestoreTitle")));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseRestoreHelp")));
        formContainer.add(restoreStatus);
        refreshRestoreStatus();

        depositRow(formContainer, T10Databases.COMPTES);
        depositRow(formContainer, T10Databases.CONFIGURATION);

        // The coffre: received, then a rescue key and its passphrase before it is deposited. The
        // row deletes its file once this returns: a private copy waits for the passphrase.
        formContainer.add(ImportRow.builder(new String[]{".gevf"},
                        (file, fileName) -> {
                            if (file != null) {
                                Path copy = privateCopy(file.toPath());
                                askKeyThen(key -> askDepositPassphrase(key, copy, fileName));
                            }
                        })
                .label(translate("T10DataBaseRestoreFileCoffre"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "upload"))
                .confirm(
                        translate("T10DataBaseRestoreConfirmTitle"),
                        translate("T10DataBaseRestoreConfirmText"),
                        translate("T10ButtonConfirm"),
                        translate("T10ButtonCancel"))
                .messages(null, translate("T10DataBaseRestoreFailed"), null).build());

        Button cancelButton = new Button(translate("T10DataBaseRestoreCancel"), event -> {
            PendingRestore.cancel();
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.restore.cancel", "");
            new SnackBar(translate("T10DataBaseRestoreCancelled"), SnackBar.Type.SUCCESS).show();
            refreshRestoreStatus();
        });
        formContainer.add(new ButtonRow(buttonGrey, cancelButton));
    }

    /** One plain export deposited — accounts or configuration. */
    private void depositRow(FormComponent formContainer, DbStore store) {
        DatabaseTransferService transfer = AppContext.get().getDatabaseTransferService(store);
        // By its extension only: Vaadin wants the extension AND one of the MIME types when both are
        // listed, and the browser sends the type the system registered for the file — none for .sql
        // on most Windows machines, hence application/octet-stream, and every export of this screen
        // was refused ("Upload forbidden"). The content is parsed and checked anyway.
        formContainer.add(ImportRow.builder(new String[]{".sql"},
                        (file, fileName) -> {
                            if (file != null) {
                                PendingRestore.deposit(transfer, file.toPath());
                                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.restore.deposit",
                                        "base=" + store.name() + ", fichier=" + fileName);
                                refreshRestoreStatus();
                            }
                        })
                // Said beside the button and drawn on it: the row gives its button no text of its
                // own, and an empty button does not read as one.
                .label(translate("T10DataBaseRestoreFile" + capitalized(store)))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "upload"))
                .confirm(
                        translate("T10DataBaseRestoreConfirmTitle"),
                        translate("T10DataBaseRestoreConfirmText"),
                        translate("T10ButtonConfirm"),
                        translate("T10ButtonCancel"))
                .messages(
                        translate("T10DataBaseRestoreDeposited"),
                        translate("T10DataBaseRestoreFailed"),
                        null).build());
    }

    private void askDepositPassphrase(String key, Path copy, String fileName) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        PasswordField passphraseField = new PasswordField();
        passphraseField.setWidthFull();
        form.add(new PasswordFieldRow(translate("T10DataBaseVaultPassphrase"), passphraseField));

        Button depositButton = new Button(translate("T10DataBaseVaultDeposit"), event -> {
            if (passphraseField.isEmpty()) {
                new SnackBar(translate("T10ErrorPasswordRequired"), SnackBar.Type.ERROR).show();
                return;
            }
            // Spent first, right or wrong passphrase: each try costs a key.
            if (!consumeKey(key)) {
                deleteQuietly(copy);
                popup.close();
                return;
            }
            try {
                PendingRestore.depositVault(AppContext.get().getDatabaseTransferService(T10Databases.COFFRE), copy,
                        passphraseField.getValue().toCharArray());
                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.restore.deposit",
                        "base=coffre, fichier=" + fileName);
                new SnackBar(translate("T10DataBaseRestoreDeposited"), SnackBar.Type.SUCCESS).show();
            } catch (RuntimeException e) {
                new SnackBar(translate("T10DataBaseRestoreFailed") + " " + e.getMessage(), SnackBar.Type.ERROR).show();
            } finally {
                passphraseField.clear();
                deleteQuietly(copy);
                popup.close();
                refreshRestoreStatus();
            }
        });
        form.add(new ButtonRow(buttonBlue, depositButton));
        form.add(new ButtonRow(buttonGrey, new Button(translate("T10ButtonCancel"), cancel -> {
            deleteQuietly(copy);
            popup.close();
        })));
        popup.add(form);
        popup.open();
    }

    /** What waits for the next start, and a refusal at the last one. */
    private void refreshRestoreStatus() {
        Set<DbStore> deposited = PendingRestore.deposited();
        String status = deposited.isEmpty()
                ? translate("T10DataBaseRestoreNothing")
                : translate("T10DataBaseRestorePending") + " " + deposited.stream()
                .map(store -> translate(DbConfigPanel.labelKey(store)))
                .collect(Collectors.joining(", "));
        String refusal = PendingRestore.lastRefusal()
                .map(reason -> " — " + translate("T10DataBaseRestoreRefused") + " " + reason)
                .orElse("");
        restoreStatus.setText(status + refusal);
    }

    /** Asks for one rescue key — checked, not yet spent — then goes on. */
    private void askKeyThen(Consumer<String> next) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        popup.add(new EnterRescueKeyForOperation(realmId, AdminAuditLogger.currentAdminIdUser(),
                key -> {
                    popup.close();
                    next.accept(key);
                },
                popup::close, popup, translate("T10DataBaseVaultKeyAsked")));
        popup.open();
    }

    /** Spends the key at the moment it buys something; says so when it no longer can. */
    private boolean consumeKey(String key) {
        try {
            if (RescueKeys.verifyRescueKey(realmId, AdminAuditLogger.currentAdminIdUser(), key, true)) {
                return true;
            }
        } catch (TooManyAttemptsException e) {
            // Same answer: the key buys nothing now.
        }
        new SnackBar(translate("T10DataBaseVaultKeyRefused"), SnackBar.Type.ERROR).show();
        return false;
    }

    /** A copy only this process's owner reads, outlasting the upload row's own file. */
    private static Path privateCopy(Path uploaded) {
        try {
            Path copy = Files.createTempFile("t10-coffre-depot", ".gevf");
            com.projectt48.T10.functions.FilePermissions.restrictToOwner(copy);
            Files.copy(uploaded, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return copy;
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Fichier reçu illisible : " + e.getMessage(), e);
        }
    }

    private static String capitalized(DbStore store) {
        return Character.toUpperCase(store.name().charAt(0)) + store.name().substring(1);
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
