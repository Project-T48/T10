package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.db.ArchiveFormat;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.db.DbEngine;
import com.projectt48.T10.db.DbMove;
import com.projectt48.T10.db.DbPlace;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.DbStructure;
import com.projectt48.T10.db.DbStructureStore;
import com.projectt48.T10.db.InstallationIdentity;
import com.projectt48.T10.db.StructureMoves;
import com.projectt48.T10.db.T10Archive;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.dynamicpanel.DynamicPanel;
import com.projectt48.vaadinUi.components.dynamicpanel.PanelStep;
import com.projectt48.vaadinUi.components.dynamicpanel.StepBreadcrumb;
import com.projectt48.vaadinUi.components.feedback.Callout;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.ExportRow;
import com.projectt48.vaadinUi.components.form.row.ImportRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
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
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadEvent;
import com.vaadin.flow.server.streams.DownloadHandler;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * The structure screen (docs/PLAN-STRUCTURE-BASES.md): one view per database — keep it where it is,
 * or a new target, tried, with what it will hold there — then a summary which, a rescue key given,
 * locks the screen on itself and, in one action, downloads the archive of the three databases as
 * they are and validates the move. The move applies at the next restart.
 */
public class DbStructureWizard extends Composite<VerticalLayout> {

    /** The summary's index, after the three databases. */
    private static final int SUMMARY = T10Databases.STORES.size();
    private static final int POLL_MS = 1000;

    private final String realmId;
    private final VaadinSession session;
    private final String adminIdUser;
    private final DbPlaceText text;
    private final T10Databases databases;
    private final DbStructure current;
    /** The databases moved, by the views: one absent stays where it is. */
    private final Map<DbStore, StructureMoves.Planned> planned = new LinkedHashMap<>();
    private final AtomicBoolean exporting = new AtomicBoolean();

    private @Nullable String installation;
    private @Nullable DynamicPanel<PanelStep> panel;
    /** Checked, not spent: set, the summary is the only view left. */
    private volatile @Nullable String rescueKey;

    // Read by the download, on a thread that is not the one the screen runs on.
    private volatile @Nullable T10Archive source;
    private volatile @Nullable char[] sourceVaultPassphrase;
    private volatile @Nullable DbMove validated;
    private volatile @Nullable ArchiveFormat chosenFormat;
    private volatile @Nullable String chosenPassphrase;

    public DbStructureWizard(AppConfig config) {
        this.realmId = config.getRealmId();
        this.session = VaadinSession.getCurrent();
        this.adminIdUser = AdminAuditLogger.currentAdminIdUser();
        this.text = new DbPlaceText(this::translate);
        this.databases = AppContext.get().getDatabases();
        this.current = AppLifecycleObserver.structure().structure();

        getContent().setPadding(false);
        getContent().setMargin(false);
        addDetachListener(event -> event.getUI().setPollInterval(-1));
        build();
    }

    /** The screen from the start: what waits, else the four views. */
    private void build() {
        getContent().removeAll();
        planned.clear();
        rescueKey = null;
        source = null;
        sourceVaultPassphrase = null;
        validated = null;
        exporting.set(false);

        FormComponent head = new FormComponent();
        Rules rules = new Rules();
        head.add(rules.createTitle(translate("T10TitleAdminDashboardDataBaseStructure")));
        head.add(rules.createRuleLabelLeft(translate("T10DbStructureHelp")));
        getContent().add(head);

        Optional<DbMove> pending = DbStructureStore.pendingMove();
        if (pending.isPresent()) {
            // One move at a time: the one validated is withdrawn before another is prepared.
            Button cancel = new Button(translate("T10DbStructureMoveCancel"), event -> {
                StructureMoves.cancelPending();
                AdminAuditLogger.log(adminIdUser, realmId, "db.structure.cancel", "");
                new SnackBar(translate("T10DbStructureMoveCancelled"), SnackBar.Type.SUCCESS).show();
                build();
            });
            Callout callout = Callout.builder(Tone.INFO, pending.get().moved().stream().map(text::label)
                            .collect(Collectors.joining(", ")) + "\n" + translate("T10DbSystemMovePending"))
                    .title(translate("T10DbSystemMovePendingTitle")).action(cancel).build();
            callout.getElement().getStyle().set("white-space", "pre-line");
            getContent().add(callout);
            return;
        }
        DbStructureStore.lastMoveRefusal().ifPresent(reason -> getContent().add(
                DbPlaceText.callout(Tone.ERROR, translate("T10DbSystemMoveRefusedTitle"), reason)));
        try {
            installation = InstallationIdentity.current(databases).orElse(null);
        } catch (RuntimeException unreachable) {
            installation = null;
        }
        if (installation == null) {
            getContent().add(DbPlaceText.callout(Tone.ERROR, null, translate("T10DbStructureNoInstallation")));
            return;
        }

        StepBreadcrumb breadcrumb = StepBreadcrumb.builder()
                .progressBar(true)
                .stepNumbers(true)
                .build();
        // Icons in locals: a quoted icon name inside a translate(...) call would read as a key.
        FontAwesomeIcon databaseIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "database");
        FontAwesomeIcon summaryIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "clipboard-check");
        DynamicPanel<PanelStep> built = DynamicPanel.of(breadcrumb);
        this.panel = built;
        for (DbStore store : T10Databases.STORES) {
            // Kept: what was typed survives going back.
            built.add(PanelStep.lazy(text.label(store), databaseIcon, () -> storeView(store)).cache(true));
        }
        // Rebuilt at each visit: it says what the views say now.
        built.add(PanelStep.lazy(translate("T10DbStructureSummary"), summaryIcon, this::summaryView).cache(false));
        // Once a rescue key is given, the summary is the only view left.
        built.setNavigationGuard((from, to) -> rescueKey == null || to == SUMMARY);
        getContent().add(built);
    }

    // ===== One database =====

    private Component storeView(DbStore store) {
        VerticalLayout view = new VerticalLayout();
        view.setPadding(false);
        DbPlace place = current.get(store);
        view.add(DbPlaceText.callout(Tone.NEUTRAL, translate("T10DbStructureCurrent"),
                text.describe(store, place, databases.get(store))));

        DbConfig initial = place.isSupplied() ? DbConfig.h2Local() : place.config().withPassword(null);
        DbTargetForm form = new DbTargetForm(store, initial, this::translate);
        view.add(form);
        Div outcome = new Div();
        outcome.setWidthFull();
        view.add(outcome);
        // A target changed after its test is no longer the one tested.
        form.addChangeListener(() -> {
            planned.remove(store);
            outcome.removeAll();
        });

        FormComponent buttons = new FormComponent();
        buttons.add(new ButtonRow(buttonBlue, new Button(translate("T10DbStructureTestContinue"),
                event -> testAndContinue(store, form, outcome))));
        buttons.add(new ButtonRow(buttonGrey, new Button(translate("T10DbStructureSkip"), event -> {
            planned.remove(store);
            outcome.removeAll();
            panel.navigateNext();
        })));
        view.add(buttons);
        return view;
    }

    /** The target tried, kept apart from the others, then what it holds read — before anything is chosen. */
    private void testAndContinue(DbStore store, DbTargetForm form, Div outcome) {
        planned.remove(store);
        outcome.removeAll();
        DbConfig target = form.read();
        if (target == null) {
            return;
        }
        DbPlace place = current.get(store);
        if (!place.isSupplied() && target.equals(place.config())) {
            new SnackBar(translate("T10DbStructureSameTarget"), SnackBar.Type.ERROR).show();
            return;
        }
        DbConnectivityTester.Result tried = form.test(target);
        if (!tried.success()) {
            new SnackBar(tried.message(), SnackBar.Type.ERROR).show();
            return;
        }
        Map<DbStore, DbConfig> others = new LinkedHashMap<>();
        planned.forEach((other, one) -> others.put(other, one.place().config()));
        StructureMoves.Inspection found;
        try {
            Optional<DbStore> shared = StructureMoves.sharedWith(store, target, others, databases);
            if (shared.isPresent()) {
                new SnackBar(translate("T10DataBaseSeparationRefused") + " « " + text.label(shared.get()) + " ».",
                        SnackBar.Type.ERROR).show();
                return;
            }
            found = StructureMoves.inspect(store, target, current, databases);
        } catch (SQLException | RuntimeException e) {
            // What the server said stays in the log: the screen would otherwise probe the network.
            LogAPI.warn("DbStructureWizard", "[T10] Database '" + store.name() + "': the target could not be read: "
                    + e.getMessage());
            new SnackBar(translate("T10DbStructureInspectFailed") + " " + inspectFailure(e), SnackBar.Type.ERROR).show();
            return;
        }
        DbPlace next = DbPlace.internal(target, DbPlace.Origin.SCREEN);
        switch (found.held()) {
            case SAME_DATABASE -> {
                planned.put(store, new StructureMoves.Planned(next, DbMove.Content.KEEP, found.installationId()));
                outcome.add(DbPlaceText.callout(Tone.SUCCESS, null, translate("T10DbStructureHeldSame")));
                panel.navigateNext();
            }
            case OTHER_INSTALLATION -> {
                planned.put(store, new StructureMoves.Planned(next, DbMove.Content.KEEP, found.installationId()));
                outcome.add(DbPlaceText.callout(Tone.WARNING, null, translate("T10DbStructureHeldOther") + " "
                        + found.installationId()));
                panel.navigateNext();
            }
            case OLDER_DATABASE -> outcome.add(DbPlaceText.callout(Tone.ERROR, null, translate("T10DbStructureHeldOlder")));
            case EMPTY -> outcome.add(contentChoice(store, next));
        }
    }

    /** An empty target: filled from the archive, or started empty after a confirmation. */
    private Component contentChoice(DbStore store, DbPlace next) {
        FormComponent choice = new FormComponent(LabelPosition.ASIDE);
        choice.add(DbPlaceText.callout(Tone.INFO, null, translate("T10DbStructureHeldEmpty")));
        Select<DbMove.Content> contents = new Select<>();
        contents.setItems(DbMove.Content.IMPORT, DbMove.Content.EMPTY);
        contents.setItemLabelGenerator(text::content);
        choice.add(new SelectRow<>(translate("T10DbStructureContentLabel"), contents));
        PasswordField vaultPassphrase = new PasswordField();
        vaultPassphrase.setWidthFull();
        Div importBox = new Div();
        importBox.setWidthFull();
        choice.add(importBox);
        contents.addValueChangeListener(event -> {
            importBox.removeAll();
            if (event.getValue() == DbMove.Content.IMPORT) {
                importBox.add(archiveBox(store, vaultPassphrase));
            }
        });
        choice.add(new ButtonRow(buttonBlue, new Button(translate("T10DbStructureContinue"),
                event -> chooseContent(store, next, contents.getValue(), vaultPassphrase))));
        return choice;
    }

    /** The archive, given once for every view, and — for the vault — the passphrase of its vault. */
    private Component archiveBox(DbStore store, PasswordField vaultPassphrase) {
        FormComponent box = new FormComponent(LabelPosition.ASIDE);
        Span status = new Span(archiveStatus());
        box.add(status);
        box.add(ImportRow.builder(new String[]{".zip", ".gz"},
                        (file, fileName) -> {
                            byte[] content;
                            try {
                                content = Files.readAllBytes(file.toPath());
                            } catch (IOException e) {
                                throw new IllegalStateException(e.getMessage(), e);
                            }
                            T10Archive read = T10Archive.read(content);
                            if (source != null) {
                                // Checked against the archive it replaces: chosen again against this one.
                                planned.values().removeIf(one -> one.content() == DbMove.Content.IMPORT);
                                new SnackBar(translate("T10DbStructureArchiveReplaced"), SnackBar.Type.SUCCESS).show();
                            }
                            source = read;
                            sourceVaultPassphrase = null;
                            status.setText(archiveStatus());
                            AdminAuditLogger.log(adminIdUser, realmId, "db.structure.archive",
                                    "file=" + fileName + ", installation=" + read.installationId() + ", t10=" + read.t10Version());
                        })
                .label(translate("T10DbStructureArchiveUpload"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "upload"))
                .confirm(translate("T10DbStructureArchiveConfirmTitle"), translate("T10DbStructureArchiveConfirmText"),
                        translate("T10ButtonConfirm"), translate("T10ButtonCancel"))
                .messages(translate("T10DbStructureArchiveLoaded"), translate("T10DbStructureArchiveRefused"), null)
                .build());
        if (store.equals(T10Databases.VAULT)) {
            box.add(new PasswordFieldRow(translate("T10DbStructureArchivePassphrase"), vaultPassphrase));
        }
        return box;
    }

    private String archiveStatus() {
        T10Archive loaded = source;
        if (loaded == null) {
            return translate("T10DbStructureArchiveNone");
        }
        return translate("T10DbStructureArchiveLoadedFrom") + " " + loaded.installationId() + " — T10 "
                + loaded.t10Version() + " — " + loaded.created() + ".";
    }

    private void chooseContent(DbStore store, DbPlace next, @Nullable DbMove.Content content, PasswordField vaultPassphrase) {
        if (content == null) {
            new SnackBar(translate("T10DbStructureContentRequired"), SnackBar.Type.ERROR).show();
            return;
        }
        if (content == DbMove.Content.EMPTY) {
            confirmEmpty(store, next);
            return;
        }
        T10Archive archive = source;
        if (archive == null) {
            new SnackBar(translate("T10DbStructureArchiveNone"), SnackBar.Type.ERROR).show();
            return;
        }
        DbEngine engine = DbEngine.of(next.config().type());
        DatabaseTransferService transfer = AppContext.get().getDatabaseTransferService(store);
        try {
            if (store.equals(T10Databases.VAULT)) {
                if (vaultPassphrase.isEmpty()) {
                    new SnackBar(translate("T10ErrorPasswordRequired"), SnackBar.Type.ERROR).show();
                    return;
                }
                char[] passphrase = vaultPassphrase.getValue().toCharArray();
                StructureMoves.checkVault(archive, passphrase.clone(), transfer, engine);
                sourceVaultPassphrase = passphrase;
            } else {
                transfer.checkDataExport(archive.export(store), engine);
            }
        } catch (IllegalStateException refused) {
            new SnackBar(translate("T10DbStructureArchiveNotSuitable") + " " + refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        } finally {
            vaultPassphrase.clear();
        }
        planned.put(store, new StructureMoves.Planned(next, DbMove.Content.IMPORT, null));
        panel.navigateNext();
    }

    /** Says what an empty database entails for this one, before it is chosen. */
    private void confirmEmpty(DbStore store, DbPlace next) {
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader(translate("T10DbStructureEmptyTitle") + " — " + text.label(store));
        dialog.setText(translate(switch (store.name()) {
            case "accounts" -> "T10DbStructureEmptyAccounts";
            case "vault" -> "T10DbStructureEmptyVault";
            default -> "T10DbStructureEmptyConfiguration";
        }));
        dialog.setConfirmText(translate("T10DbStructureEmptyConfirm"));
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelText(translate("T10ButtonCancel"));
        dialog.setCancelable(true);
        dialog.addConfirmListener(event -> {
            planned.put(store, new StructureMoves.Planned(next, DbMove.Content.EMPTY, null));
            panel.navigateNext();
        });
        dialog.open();
    }

    // ===== Summary =====

    private Component summaryView() {
        VerticalLayout view = new VerticalLayout();
        view.setPadding(false);
        List<String> lines = new ArrayList<>();
        for (DbStore store : T10Databases.STORES) {
            StructureMoves.Planned one = planned.get(store);
            lines.add(text.label(store) + " : " + (one == null ? translate("T10DbStructureSummaryKept")
                    : text.shortTarget(store, one.place().config()) + " — " + text.content(one.content())));
        }
        T10Archive archive = source;
        if (archive != null && planned.values().stream().anyMatch(one -> one.content() == DbMove.Content.IMPORT)) {
            lines.add(archiveStatus());
        }
        view.add(DbPlaceText.callout(Tone.NEUTRAL, translate("T10DbStructureSummaryTitle"), String.join("\n", lines)));

        StructureMoves.Plan plan = StructureMoves.plan(installation, planned, archive, System.currentTimeMillis());
        if (plan.problem() != null) {
            validated = null;
            view.add(DbPlaceText.callout(plan.problem() == StructureMoves.PlanProblem.NOTHING_MOVED ? Tone.INFO : Tone.ERROR,
                    null, translate(switch (plan.problem()) {
                        case NOTHING_MOVED -> "T10DbStructurePlanNothing";
                        case INSTALLATIONS_MIXED -> "T10DbStructurePlanMixed";
                        case NO_ARCHIVE -> "T10DbStructurePlanNoArchive";
                        case ARCHIVE_OF_ANOTHER_INSTALLATION -> "T10DbStructurePlanArchiveOther";
                    })));
            return view;
        }
        validated = plan.move();
        view.add(DbPlaceText.callout(Tone.INFO, null, translate("T10DbStructureSummaryHelp")));
        Div keyBox = new Div();
        keyBox.setWidthFull();
        Div finishBox = new Div();
        finishBox.setWidthFull();
        if (rescueKey == null) {
            keyBox.add(keyForm(() -> {
                // The key component goes: the screen is locked on the summary from now on.
                keyBox.removeAll();
                keyBox.setVisible(false);
                finishBox.add(finishForm(finishBox));
            }));
        } else {
            finishBox.add(finishForm(finishBox));
        }
        view.add(keyBox, finishBox);
        return view;
    }

    /** One rescue key, checked — it is spent by the action it buys, not before. */
    private Component keyForm(Runnable onValid) {
        FormComponent box = new FormComponent();
        box.add(new Rules().createRuleLabelLeft(translate("T10DbStructureKeyAsked")));
        OtpField key = new OtpField(RescueKeys.getRescueKeyLength(), 1, true);
        box.add(new OtpFieldRow(null, key));
        key.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(realmId, adminIdUser, code, false)) {
                    rescueKey = code;
                    onValid.run();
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
        key.focus();
        return box;
    }

    /** The passphrase of the archive and its format; all filled, the one action is offered. */
    private Component finishForm(Div finishBox) {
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

        Div exportBox = new Div();
        exportBox.setWidthFull();
        form.add(exportBox);
        DownloadHandler handler = event -> exportAndInitialise(event, finishBox);
        Runnable refresh = () -> {
            boolean ready = binder.isValid() && formats.getValue() != null;
            chosenPassphrase = ready ? passphraseRow.getValue() : null;
            chosenFormat = ready ? formats.getValue() : null;
            exportBox.removeAll();
            exportBox.add(ExportRow.builder(buttonRed, translate("T10DbStructureExportInitialise"), handler)
                    .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "file-zipper"))
                    .available(ready, translate("T10DbStructureExportNotReady")).build());
        };
        binder.addValueChangeListener(event -> refresh.run());
        formats.addValueChangeListener(event -> refresh.run());
        refresh.run();
        form.add(new ButtonRow(buttonGrey, new Button(translate("T10DbStructureAbandon"), event -> {
            UI.getCurrent().setPollInterval(-1);
            build();
        })));
        // The download does not come back to the screen by itself: it looks for what it said.
        UI.getCurrent().setPollInterval(POLL_MS);
        return form;
    }

    /**
     * The one action: the rescue key spent, the archive of the three databases as they are written
     * to the download — what the move imports deposited on the way — then the move validated for the
     * next restart. Anything failing abandons the move: nothing waits.
     */
    private void exportAndInitialise(DownloadEvent event, Div finishBox) throws IOException {
        UI ui = event.getUI();
        DbMove move = validated;
        ArchiveFormat format = chosenFormat;
        String passphrase = chosenPassphrase;
        String key = rescueKey;
        if (move == null || format == null || passphrase == null || key == null || !exporting.compareAndSet(false, true)) {
            event.getResponse().setStatus(409);
            return;
        }
        char[] archivePassphrase = passphrase.toCharArray();
        String failure = null;
        try {
            if (!spend(key)) {
                failure = "key";
                event.getResponse().setStatus(403);
                return;
            }
            byte[] archive = StructureMoves.prepare(databases, AppContext.get()::getDatabaseTransferService, move,
                    source, sourceVaultPassphrase, format, archivePassphrase);
            event.setFileName(T10Archive.fileName(format, Instant.now()));
            event.setContentType(format.mediaType());
            event.setContentLength(archive.length);
            try (OutputStream out = event.getOutputStream()) {
                out.write(archive);
            }
            StructureMoves.arm(move);
            AdminAuditLogger.log(adminIdUser, realmId, "db.structure.move", describe(move) + ", format=" + format
                    + ", archiveBytes=" + archive.length);
        } catch (IOException | RuntimeException e) {
            failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            StructureMoves.abandon();
            LogAPI.error("DbStructureWizard", "[T10] Move abandoned: " + failure, e);
            AdminAuditLogger.log(adminIdUser, realmId, "db.structure.abandon", failure);
            // Said to the browser too, when nothing has been sent yet.
            event.getResponse().setStatus(500);
        } finally {
            Arrays.fill(archivePassphrase, '\0');
            String reason = failure;
            ui.access(() -> {
                ui.setPollInterval(-1);
                if (reason == null) {
                    showArmed();
                } else {
                    showAbandoned(finishBox, "key".equals(reason) ? translate("T10DataBaseVaultKeyRefused") : reason);
                }
            });
        }
    }

    /** Why a target could not be read, repeating nothing its server sent (DbConnectivityTester#failureKind). */
    private static String inspectFailure(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return DbConnectivityTester.failureKind(sql.getSQLState());
            }
        }
        return failure.getMessage();
    }

    /** Spends the key at the moment it buys something. */
    private boolean spend(String key) {
        try {
            return RescueKeys.verifyRescueKey(realmId, adminIdUser, key, true);
        } catch (TooManyAttemptsException e) {
            return false;
        }
    }

    private void showArmed() {
        getContent().removeAll();
        FormComponent head = new FormComponent();
        head.add(new Rules().createTitle(translate("T10TitleAdminDashboardDataBaseStructure")));
        getContent().add(head);
        getContent().add(DbPlaceText.callout(Tone.SUCCESS, translate("T10DbStructureArmedTitle"),
                translate("T10DbStructureArmed")));
    }

    private void showAbandoned(Div finishBox, String reason) {
        // The key is spent, or the archive could not be made: the screen starts again.
        finishBox.removeAll();
        Button again = new Button(translate("T10DbStructureRestart"), event -> build());
        Callout callout = Callout.builder(Tone.ERROR, translate("T10DbStructureAbandoned") + "\n" + reason)
                .title(translate("T10DbStructureAbandonedTitle")).action(again).build();
        callout.getElement().getStyle().set("white-space", "pre-line");
        finishBox.add(callout);
    }

    /** The move for the audit trail: places masked, never a password. */
    private static String describe(DbMove move) {
        return move.moved().stream()
                .map(store -> store.name() + "=" + move.get(store).content() + "@" + move.get(store).place())
                .collect(Collectors.joining(", ", "moved=[", "]"))
                + ", installation=" + move.installationId() + ", validatedOn=" + move.validatedOn();
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
