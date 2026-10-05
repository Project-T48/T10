package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.db.DbEngine;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.InternalH2;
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
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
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
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * Admin screen for backing up T10's three databases and restoring them (docs/PLAN-TROIS-BASES.md,
 * step 6).
 */
public class DbTransfer extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;
    private final Span restoreStatus = new Span();
    /** The local H2 files left behind, as long as there are any (internalH2Block). */
    private final FormComponent leftoverForm = new FormComponent();
    /** Databases whose local file was exported as an archive from this screen. */
    private final Set<DbStore> archived = ConcurrentHashMap.newKeySet();

    public DbTransfer(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent();

        formContainer.add(new Rules().createTitle(translate("T10DataBaseTransferTitle")));

        exportBlock(formContainer, T10Databases.ACCOUNTS);
        formContainer.add(new Rules().createRuleGuideLine());
        exportBlock(formContainer, T10Databases.CONFIGURATION);
        formContainer.add(new Rules().createRuleGuideLine());
        vaultExportBlock(formContainer);
        // Only when a local H2 file is still there after a change of target.
        formContainer.add(leftoverForm);
        internalH2Block();
        formContainer.add(new Rules().createRuleGuideLine());
        restoreBlock(formContainer);

        getContent().add(formContainer);
    }

    /** What the export list offers: the portable data export, and H2's own script when it can be read. */
    private enum ExportFormat {
        /** INSERTs and counters, restorable on either engine — the header says so. */
        DATA("T10DataBaseTransferFormatData", ".sql", EnumSet.allOf(DbEngine.class)),
        /** H2's SCRIPT, schema included: a backup for H2's own tools, which a restore here refuses. */
        H2_SCRIPT("T10DataBaseTransferFormatH2", "-h2.sql", EnumSet.of(DbEngine.H2));

        private final String labelKey;
        private final String fileSuffix;
        private final Set<DbEngine> engines;

        ExportFormat(String labelKey, String fileSuffix, Set<DbEngine> engines) {
            this.labelKey = labelKey;
            this.fileSuffix = fileSuffix;
            this.engines = engines;
        }
    }

    /**
     * Exports of the accounts or the configuration, its own tables only: one list of formats — each
     * headed by the engines it suits — and one button.
     */
    private void exportBlock(FormComponent formContainer, DbStore store) {
        DatabaseTransferService transfer = AppContext.get().getDatabaseTransferService(store);
        boolean isH2 = !AppContext.get().getDatabases().get(store).isPostgreSql();
        formContainer.add(new Rules().createTitle(translate(DbConfigPanel.labelKey(store))));

        // The data export reads with plain JDBC, so every engine offers it; H2's script only an H2.
        Select<ExportFormat> formats = new Select<>();
        formats.setItems(isH2 ? List.of(ExportFormat.DATA, ExportFormat.H2_SCRIPT) : List.of(ExportFormat.DATA));
        formats.setItemLabelGenerator(format -> DbEngine.names(format.engines) + " — " + translate(format.labelKey));
        formats.setValue(ExportFormat.DATA);
        // Read when the download starts, which is not on the thread that owns the list.
        ExportFormat[] chosen = {ExportFormat.DATA};
        formats.addValueChangeListener(event -> chosen[0] = event.getValue() != null ? event.getValue() : ExportFormat.DATA);
        formContainer.add(new SelectRow<>(translate("T10DataBaseTransferFormat"), formats));

        formContainer.add(ExportRow.builder(buttonBlue, translate("T10DataBaseTransferExport"),
                        DownloadHandler.fromInputStream(event -> {
                            ExportFormat format = chosen[0];
                            return export("t10-" + store.name() + "-export" + format.fileSuffix,
                                    format == ExportFormat.H2_SCRIPT ? transfer::exportH2Script : transfer::exportPostgresData);
                        }))
                .available(true, null).build());
    }

    /**
     * The vault's export: a rescue key, then a passphrase under the realm's password rule, which
     * locks the file — no H2 dump, which would leave it in clear.
     */
    private void vaultExportBlock(FormComponent formContainer) {
        formContainer.add(new Rules().createTitle(translate(DbConfigPanel.labelKey(T10Databases.VAULT))));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10DataBaseVaultExportHelp")));
        Button exportButton = new Button(translate("T10DataBaseVaultExport"),
                event -> askKeyThen(key -> askExportPassphrase(key, currentVaultExport())));
        formContainer.add(new ButtonRow(buttonBlue, exportButton));
    }

    /**
     * What the passphrase popup locks and offers: the file's name, a word for the audit trail, how to
     * produce the locked bytes, and what to do once they exist.
     */
    private record VaultExport(String fileName, String auditNote, Function<char[], byte[]> lock, Runnable exported) {
    }

    /** The vault as it runs now. */
    private static VaultExport currentVaultExport() {
        return new VaultExport(LockedExport.fileName(T10Databases.VAULT), "",
                passphrase -> LockedExport.of(AppContext.get().getDatabaseTransferService(T10Databases.VAULT), passphrase),
                () -> {
                });
    }

    private void askExportPassphrase(String key, VaultExport source) {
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
                locked = source.lock().apply(passphrase[0].toCharArray());
            } catch (RuntimeException e) {
                LogAPI.error("DbTransfer", "[T10] Vault export failed: " + e.getMessage(), e);
                new SnackBar(translate("T10DataBaseVaultExportFailed"), SnackBar.Type.ERROR).show();
                popup.close();
                return;
            } finally {
                passphrase[0] = null;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.export",
                    "database=vault, " + source.auditNote() + "locked, bytes=" + locked.length);
            source.exported().run();
            String fileName = source.fileName();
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
     * T10's own H2 file of a database that now runs elsewhere (InternalH2): still on disk with what
     * it held, and shown only while it is. It is exported as an archive — the data export, the vault
     * locked as ever — or deleted after a confirmation that says whether an archive was exported
     * from this screen.
     */
    private void internalH2Block() {
        leftoverForm.clear();
        boolean shown = false;
        for (DbStore store : T10Databases.STORES) {
            if (!InternalH2.isLeftOver(AppContext.get().getDatabases().get(store))) {
                continue;
            }
            shown = true;
            leftoverForm.add(new Rules().createRuleGuideLine());
            leftoverForm.add(new Rules().createTitle(translate(DbConfigPanel.labelKey(store)) + " — "
                    + translate("T10DataBaseLeftoverTitle")));
            leftoverForm.add(new Rules().createRuleLabelLeft(translate("T10DataBaseLeftoverHelp") + " "
                    + translate("T10DataBaseLeftoverSize") + " " + (InternalH2.size(store) + 1023) / 1024 + " kB."));
            if (store.equals(T10Databases.VAULT)) {
                // Locked like the vault's export, with a rescue key and a passphrase.
                Button archive = new Button(translate("T10DataBaseLeftoverExport"), event -> askKeyThen(
                        key -> askExportPassphrase(key, archiveOfVault())));
                leftoverForm.add(new ButtonRow(buttonBlue, archive));
            } else {
                leftoverForm.add(ExportRow.builder(buttonBlue, translate("T10DataBaseLeftoverExport"),
                                DownloadHandler.fromInputStream(event -> export("t10-" + store.name() + "-archive.sql",
                                        target -> {
                                            InternalH2.read(store, local -> {
                                                local.exportPostgresData(target);
                                                return null;
                                            });
                                            archived.add(store);
                                        })))
                        .available(true, null).build());
            }
            leftoverForm.add(new ButtonRow(buttonRed, new Button(translate("T10DataBaseLeftoverRemove"),
                    event -> confirmRemoval(store))));
        }
        leftoverForm.setVisible(shown);
    }

    /** The vault's local file as an archive: its data export, locked. */
    private VaultExport archiveOfVault() {
        return new VaultExport(LockedExport.archiveFileName(T10Databases.VAULT), "archive, ",
                passphrase -> InternalH2.read(T10Databases.VAULT, local -> LockedExport.of(local, passphrase)),
                () -> archived.add(T10Databases.VAULT));
    }

    /** Asks before deleting the file — and says whether an archive has been taken first. */
    private void confirmRemoval(DbStore store) {
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader(translate("T10DataBaseLeftoverRemoveTitle"));
        dialog.setText(translate("T10DataBaseLeftoverRemoveText") + " "
                + translate(archived.contains(store) ? "T10DataBaseLeftoverArchived" : "T10DataBaseLeftoverNotArchived"));
        dialog.setConfirmText(translate("T10DataBaseLeftoverRemoveConfirm"));
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelText(translate("T10ButtonCancel"));
        dialog.setCancelable(true);
        dialog.addConfirmListener(event -> {
            try {
                InternalH2.remove(store);
            } catch (IllegalStateException failed) {
                new SnackBar(translate("T10DataBaseLeftoverRemoveFailed") + " " + failed.getMessage(),
                        SnackBar.Type.ERROR).show();
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.h2.remove",
                    "database=" + store.name() + ", archived=" + archived.contains(store));
            archived.remove(store);
            new SnackBar(translate("T10DataBaseLeftoverRemoved"), SnackBar.Type.SUCCESS).show();
            internalH2Block();
        });
        dialog.open();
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

        depositRow(formContainer, T10Databases.ACCOUNTS);
        depositRow(formContainer, T10Databases.CONFIGURATION);

        // The vault: received, then a rescue key and its passphrase before it is deposited.
        formContainer.add(ImportRow.builder(new String[]{".gevf"},
                        (file, fileName) -> {
                            if (file != null) {
                                Path copy = privateCopy(file.toPath());
                                askKeyThen(key -> askDepositPassphrase(key, copy, fileName));
                            }
                        })
                .label(translate("T10DataBaseRestoreFileVault"))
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
        // listed, and the browser sends the type the system registered for the file
        formContainer.add(ImportRow.builder(new String[]{".sql"},
                        (file, fileName) -> {
                            if (file != null) {
                                PendingRestore.deposit(transfer, file.toPath());
                                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.restore.deposit",
                                        "database=" + store.name() + ", file=" + fileName);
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
                PendingRestore.depositVault(AppContext.get().getDatabaseTransferService(T10Databases.VAULT), copy,
                        passphraseField.getValue().toCharArray());
                AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "db.restore.deposit",
                        "database=vault, file=" + fileName);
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
            Path copy = Files.createTempFile("t10-vault-deposit", ".gevf");
            com.projectt48.T10.functions.FilePermissions.restrictToOwner(copy);
            Files.copy(uploaded, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return copy;
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Received file unreadable: " + e.getMessage(), e);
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
                    "file=" + fileName + ", bytes=" + content.length);
            return new DownloadResponse(new ByteArrayInputStream(content), fileName,
                    "application/sql", content.length);
        } catch (IOException | RuntimeException e) {
            LogAPI.error("DbTransfer", "[T10] Export failed for " + fileName + ": " + e);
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
