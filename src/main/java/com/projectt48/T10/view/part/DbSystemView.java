package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.db.ArchiveFormat;
import com.projectt48.T10.db.DbMove;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.DbStructure;
import com.projectt48.T10.db.DbStructureStore;
import com.projectt48.T10.db.ExportHeader;
import com.projectt48.T10.db.InstallationIdentity;
import com.projectt48.T10.db.StructureBoot;
import com.projectt48.T10.db.T10Archive;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.ExportRow;
import com.projectt48.vaadinUi.components.form.row.IntegerFieldRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadEvent;
import com.vaadin.flow.server.streams.DownloadHandler;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * Where T10's three databases are at this start, and who decided it (docs/PLAN-STRUCTURE-BASES.md) —
 * the structure changes from the structure screen, at the next restart. Here also: the export of a
 * set — the three databases at one instant, a rescue key spent for each (decision 32) — and the
 * largest file an import or an export may be (decision 40).
 */
public class DbSystemView extends Composite<VerticalLayout> {

    private static final long MEBIBYTE = 1024L * 1024;
    private static final int POLL_MS = 1000;

    private final String realmId;
    private final VaadinSession session;
    private final String adminIdUser;
    private final DbPlaceText text;
    private final Div exportBox = new Div();
    private final AtomicBoolean exporting = new AtomicBoolean();

    // Read by the download, on a thread that is not the one the screen runs on.
    private volatile @Nullable String rescueKey;
    private volatile @Nullable ArchiveFormat chosenFormat;
    private volatile @Nullable String chosenPassphrase;

    public DbSystemView(AppConfig config) {
        this.realmId = config.getRealmId();
        this.session = VaadinSession.getCurrent();
        this.adminIdUser = AdminAuditLogger.currentAdminIdUser();
        this.text = new DbPlaceText(this::translate);

        getContent().setPadding(false);
        getContent().setMargin(false);
        addDetachListener(event -> event.getUI().setPollInterval(-1));
        FormComponent form = new FormComponent();
        Rules rules = new Rules();
        form.add(rules.createTitle(translate("T10TitleAdminDashboardDataBaseSystem")));
        form.add(rules.createRuleLabelLeft(translate("T10DbSystemHelp")));

        StructureBoot boot = AppLifecycleObserver.structure();
        DbStructure structure = boot.structure();
        T10Databases databases = AppContext.get().getDatabases();

        String instance = T10Instance.id();
        Optional<String> carried = carried(databases);
        form.add(DbPlaceText.callout(carried.isPresent() && carried.get().equals(instance) ? Tone.INFO : Tone.WARNING,
                translate("T10DbSystemInstallation"), instance + " — " + T10Instance.folder()
                        + (carried.isPresent() && carried.get().equals(instance) ? ""
                        : "\n" + translate("T10DbSystemNoInstallation"))));

        for (DbStore store : T10Databases.STORES) {
            form.add(DbPlaceText.callout(Tone.NEUTRAL, text.label(store),
                    text.describe(store, structure.get(store), databases.get(store))));
        }

        for (StructureBoot.HostDifference difference : boot.hostDifferences()) {
            String what = difference.givesItsOwnPool()
                    ? translate("T10DbSystemHostGivesPool")
                    : translate("T10DbSystemHostDescribes") + " " + text.shortTarget(difference.store(),
                    difference.declared().config());
            form.add(DbPlaceText.callout(Tone.WARNING, translate("T10DbSystemHostDiffersTitle"),
                    text.label(difference.store()) + " : " + what + ".\n" + translate("T10DbSystemHostIgnored")));
        }

        Optional<DbMove> pending = DbStructureStore.pendingMove();
        pending.ifPresent(move -> form.add(DbPlaceText.callout(Tone.INFO, translate("T10DbSystemMovePendingTitle"),
                move.moved().stream().map(text::label).collect(Collectors.joining(", ")) + "\n"
                        + translate("T10DbSystemMovePending"))));
        DbStructureStore.lastMoveRefusal().ifPresent(reason -> form.add(DbPlaceText.callout(Tone.ERROR,
                translate("T10DbSystemMoveRefusedTitle"), reason)));
        getContent().add(form);
        getContent().add(new LeftDatabasesPart(realmId, adminIdUser, text, this::translate, boot::structure));
        getContent().add(new LostSecretsPart(realmId, adminIdUser, this::translate, () -> AppContext.get().getDatabases()));

        FormComponent export = new FormComponent();
        export.add(rules.createTitle(translate("T10DbSystemExportTitle")));
        export.add(rules.createRuleLabelLeft(translate("T10DbSystemExportHelp")));
        exportBox.setWidthFull();
        export.add(exportBox);
        getContent().add(export);
        showExportKey();

        getContent().add(limitForm());
    }

    // ===== Export of a set =====

    /** One rescue key, checked — spent by the export it buys, one key per export. */
    private void showExportKey() {
        exportBox.removeAll();
        rescueKey = null;
        FormComponent box = new FormComponent();
        box.add(new Rules().createRuleLabelLeft(translate("T10DbSystemExportKeyAsked")));
        OtpField key = new OtpField(RescueKeys.getRescueKeyLength(), 1, true);
        box.add(new OtpFieldRow(null, key));
        key.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(realmId, adminIdUser, code, false)) {
                    rescueKey = code;
                    exportBox.removeAll();
                    exportBox.add(exportForm());
                    return;
                }
                key.clearAndFocus();
                new SnackBar(translate("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
            } catch (TooManyAttemptsException e) {
                key.clearAndFocus();
                new SnackBar(translate("T10SnackbarTooManyAttempts") + " (" + e.getRetryAfterSeconds() + "s)",
                        SnackBar.Type.ERROR).show();
            }
        });
        exportBox.add(box);
    }

    /** The passphrase that locks the vault's file, and the format; both chosen, the export is offered. */
    private Component exportForm() {
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        form.add(new Rules().createRuleLabelLeft(translate("T10DbStructurePassphraseHelp")));
        // The realm's password rule, as for an account's password.
        PasswordConfirmationRow passphraseRow = PasswordEntry.create(realmId, session);
        form.add(passphraseRow);
        Binder<String[]> binder = new Binder<>();
        binder.forField(passphraseRow)
                .asRequired(translate("T10ErrorPasswordRequired"))
                .withValidator(value -> Accounts.isPasswordValid(realmId, value),
                        Accounts.getPasswordRequirements(realmId, session))
                .bind(holder -> holder[0], (holder, value) -> holder[0] = value);
        binder.readBean(new String[1]);

        Select<ArchiveFormat> formats = new Select<>();
        formats.setItems(ArchiveFormat.values());
        formats.setItemLabelGenerator(format -> translate(format == ArchiveFormat.ZIP
                ? "T10DbStructureFormatZip" : "T10DbStructureFormatTarGz"));
        form.add(new SelectRow<>(translate("T10DbStructureFormatLabel"), formats));

        Div downloadBox = new Div();
        downloadBox.setWidthFull();
        form.add(downloadBox);
        DownloadHandler handler = this::exportSet;
        Runnable refresh = () -> {
            boolean ready = binder.isValid() && formats.getValue() != null;
            chosenPassphrase = ready ? passphraseRow.getValue() : null;
            chosenFormat = ready ? formats.getValue() : null;
            downloadBox.removeAll();
            downloadBox.add(ExportRow.builder(buttonRed, translate("T10DbSystemExportButton"), handler)
                    .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "file-export"))
                    .available(ready, translate("T10DbStructureExportNotReady")).build());
        };
        binder.addValueChangeListener(event -> refresh.run());
        formats.addValueChangeListener(event -> refresh.run());
        refresh.run();
        // The download does not come back to the screen by itself: it looks for what it said.
        UI.getCurrent().setPollInterval(POLL_MS);
        return form;
    }

    /**
     * The export: the rescue key spent, then the three databases written at one instant into the
     * download as it is made — a set, its identifier in each file.
     */
    private void exportSet(DownloadEvent event) throws IOException {
        UI ui = event.getUI();
        ArchiveFormat format = chosenFormat;
        String passphrase = chosenPassphrase;
        String key = rescueKey;
        if (format == null || passphrase == null || key == null || !exporting.compareAndSet(false, true)) {
            event.getResponse().setStatus(409);
            return;
        }
        char[] setPassphrase = passphrase.toCharArray();
        String failure = null;
        ExportHeader.SetMark mark = null;
        try {
            if (!spend(key)) {
                failure = translate("T10DataBaseVaultKeyRefused");
                event.getResponse().setStatus(403);
                return;
            }
            event.setFileName(T10Archive.fileName(T10Archive.EXPORT_PREFIX, format, Instant.now()));
            event.setContentType(format.mediaType());
            try (OutputStream out = event.getOutputStream()) {
                mark = T10Archive.write(format, AppContext.get()::getDatabaseTransferService, setPassphrase, out);
            }
            AdminAuditLogger.log(adminIdUser, realmId, "db.export.set", "set=" + mark.setId() + ", format=" + format);
        } catch (IOException | RuntimeException e) {
            failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            LogAPI.error("DbSystemView", "[T10] Export of a set failed: " + failure, e);
            AdminAuditLogger.log(adminIdUser, realmId, "db.export.failed", failure);
            event.getResponse().setStatus(500);
        } finally {
            Arrays.fill(setPassphrase, '\0');
            String reason = failure;
            ExportHeader.SetMark done = mark;
            ui.access(() -> {
                ui.setPollInterval(-1);
                exporting.set(false);
                // The key is spent either way: the next export asks for another.
                showExportKey();
                if (reason == null && done != null) {
                    exportBox.addComponentAsFirst(DbPlaceText.callout(Tone.SUCCESS, translate("T10DbSystemExportDone"),
                            done.setId() + " — " + done.created()));
                } else {
                    exportBox.addComponentAsFirst(DbPlaceText.callout(Tone.ERROR, translate("T10DbSystemExportFailed"),
                            String.valueOf(reason)));
                }
            });
        }
    }

    /** Spends the key at the moment it buys something. */
    private boolean spend(String key) {
        try {
            return RescueKeys.verifyRescueKey(realmId, adminIdUser, key, true);
        } catch (TooManyAttemptsException e) {
            return false;
        }
    }

    // ===== Largest file =====

    /** The one bound of every import and export of the databases, in megabytes. */
    private Component limitForm() {
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        Rules rules = new Rules();
        form.add(rules.createTitle(translate("T10DbSystemLimitTitle")));
        form.add(rules.createRuleLabelLeft(translate("T10DbSystemLimitHelp")));
        IntegerField megabytes = new IntegerField();
        megabytes.setWidthFull();
        megabytes.setMin((int) (TransferLimit.MIN_BYTES / MEBIBYTE));
        megabytes.setMax((int) (TransferLimit.MAX_BYTES / MEBIBYTE));
        megabytes.setStepButtonsVisible(true);
        megabytes.setValue((int) (TransferLimit.maxBytes() / MEBIBYTE));
        form.add(new IntegerFieldRow(translate("T10DbSystemLimitLabel"), megabytes));
        form.add(new ButtonRow(buttonBlue, new Button(translate("T10DbSystemLimitSave"), event -> {
            Integer value = megabytes.getValue();
            try {
                if (value == null) {
                    throw new IllegalArgumentException("empty");
                }
                TransferLimit.set(value * MEBIBYTE);
            } catch (IllegalArgumentException outOfRange) {
                new SnackBar(translate("T10DbSystemLimitRange"), SnackBar.Type.ERROR).show();
                return;
            } catch (IllegalStateException notSaved) {
                new SnackBar(notSaved.getMessage(), SnackBar.Type.ERROR).show();
                return;
            }
            AdminAuditLogger.log(adminIdUser, realmId, "db.transferLimit", "megabytes=" + value);
            new SnackBar(translate("T10DbSystemLimitSaved"), SnackBar.Type.SUCCESS).show();
        })));
        return form;
    }

    /** The instance the databases carry — empty when it cannot be read now. */
    private static Optional<String> carried(T10Databases databases) {
        try {
            return InstallationIdentity.current(databases);
        } catch (RuntimeException unreachable) {
            return Optional.empty();
        }
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
