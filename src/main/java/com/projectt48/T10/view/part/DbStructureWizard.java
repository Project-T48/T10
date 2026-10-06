package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.db.ArchiveFormat;
import com.projectt48.T10.db.DbEngine;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbMove;
import com.projectt48.T10.db.DbPlace;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.DbStructure;
import com.projectt48.T10.db.DbStructureStore;
import com.projectt48.T10.db.ExportHeader;
import com.projectt48.T10.db.ImportSet;
import com.projectt48.T10.db.InstallationIdentity;
import com.projectt48.T10.db.StructureMoves;
import com.projectt48.T10.db.T10Archive;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.T10Instance;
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
import com.projectt48.vaadinUi.components.form.row.ToggleButtonRow;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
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
 * The structure screen (docs/PLAN-STRUCTURE-BASES.md): the « Import » view first — the three files of
 * one export set, or none —, then one view per database — keep it where it is, or a target tried,
 * with what it will hold there —, then a summary which, a rescue key given, locks the screen on
 * itself and, in one action, downloads the backup archive of the three databases as they are,
 * deposits the set imported and validates the move. The move applies at the next restart.
 */
public class DbStructureWizard extends Composite<VerticalLayout> {

    /** The databases' views come after the « Import » view. */
    private static final int FIRST_STORE = 1;
    /** The summary's index, after the import and the three databases. */
    private static final int SUMMARY = FIRST_STORE + T10Databases.STORES.size();
    private static final int POLL_MS = 1000;

    // Icons as constants: a quoted icon name after a translation call would read as a key to the
    // translation check (TranslationConsistencyTest).
    private static final FontAwesomeIcon IMPORT_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "file-import");
    private static final FontAwesomeIcon DATABASE_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "database");
    private static final FontAwesomeIcon SUMMARY_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "clipboard-check");

    private final String realmId;
    private final VaadinSession session;
    private final String adminIdUser;
    private final DbPlaceText text;
    private final T10Databases databases;
    private final DbStructure current;
    private final String instance;
    /** The databases moved, by the views: one absent stays where it is. */
    private final Map<DbStore, StructureMoves.Planned> planned = new LinkedHashMap<>();
    /** What each database's view shows of the import, run when the import changes. */
    private final Map<DbStore, Runnable> storeRefreshers = new LinkedHashMap<>();
    private final AtomicBoolean exporting = new AtomicBoolean();

    private @Nullable DynamicPanel<PanelStep> panel;
    /** The three files the « Import » view was given — null until the first. */
    private @Nullable ImportSet importSet;
    /** The Summary's switch: the move may take another instance's databases. */
    private boolean takeOther;
    /** Checked, not spent: set, the summary is the only view left. */
    private volatile @Nullable String rescueKey;

    // Read by the download, on a thread that is not the one the screen runs on.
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
        this.instance = T10Instance.id();

        getContent().setPadding(false);
        getContent().setMargin(false);
        addDetachListener(event -> {
            event.getUI().setPollInterval(-1);
            // Not while the download runs: it deposits these files.
            if (!exporting.get()) {
                closeImport();
            }
        });
        build();
    }

    /** The screen from the start: what waits, else the five views. */
    private void build() {
        getContent().removeAll();
        closeImport();
        planned.clear();
        storeRefreshers.clear();
        takeOther = false;
        rescueKey = null;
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
        String carried;
        try {
            carried = InstallationIdentity.current(databases).orElse(null);
        } catch (RuntimeException unreachable) {
            carried = null;
        }
        if (!instance.equals(carried)) {
            getContent().add(DbPlaceText.callout(Tone.ERROR, null, translate("T10DbStructureNoInstallation")));
            return;
        }

        StepBreadcrumb breadcrumb = StepBreadcrumb.builder()
                .progressBar(true)
                .stepNumbers(true)
                .build();
        DynamicPanel<PanelStep> built = DynamicPanel.of(breadcrumb);
        this.panel = built;
        built.add(PanelStep.lazy(translate("T10DbStructureImport"), IMPORT_ICON, this::importView).cache(true));
        for (DbStore store : T10Databases.STORES) {
            // Kept: what was typed survives going back.
            built.add(PanelStep.lazy(text.label(store), DATABASE_ICON, () -> storeView(store)).cache(true));
        }
        // Rebuilt at each visit: it says what the views say now.
        built.add(PanelStep.lazy(translate("T10DbStructureSummary"), SUMMARY_ICON, this::summaryView).cache(false));
        // Once a rescue key is given, the summary is the only view left.
        built.setNavigationGuard((from, to) -> rescueKey == null || to == SUMMARY);
        getContent().add(built);
    }

    // ===== Import =====

    /** The three files of one set — accounts, configuration, the vault with its passphrase — or none. */
    private Component importView() {
        VerticalLayout view = new VerticalLayout();
        view.setPadding(false);
        view.add(DbPlaceText.callout(Tone.INFO, null, translate("T10DbStructureImportHelp")));
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        Map<DbStore, Span> statuses = new LinkedHashMap<>();
        PasswordField vaultPassphrase = new PasswordField();
        vaultPassphrase.setWidthFull();
        for (DbStore store : List.of(T10Databases.ACCOUNTS, T10Databases.CONFIGURATION, T10Databases.VAULT)) {
            boolean vault = store.equals(T10Databases.VAULT);
            if (vault) {
                form.add(new PasswordFieldRow(translate("T10DbStructureImportPassphrase"), vaultPassphrase));
            }
            Span status = new Span(importStatus(store));
            statuses.put(store, status);
            form.add(ImportRow.builder(new String[]{vault ? ".gevf" : ".sql"},
                            (file, fileName) -> {
                                char[] passphrase = vault ? vaultPassphrase.getValue().toCharArray() : null;
                                boolean given = importGiven();
                                try {
                                    ImportSet.Entry entry = openImport().add(store, file.toPath(), fileName, passphrase,
                                            AppContext.get().getDatabaseTransferService(store));
                                    AdminAuditLogger.log(adminIdUser, realmId, "db.structure.import.file",
                                            "store=" + store.name() + ", file=" + fileName + ", set="
                                                    + entry.header().setId() + ", instance=" + entry.header().installationId()
                                                    + ", rows=" + entry.rows());
                                } finally {
                                    if (passphrase != null) {
                                        Arrays.fill(passphrase, '\0');
                                    }
                                    vaultPassphrase.clear();
                                }
                                statuses.forEach((one, span) -> span.setText(importStatus(one)));
                                importChanged(given);
                            })
                    .label(translate(switch (store.name()) {
                        case "accounts" -> "T10DbStructureImportAccounts";
                        case "vault" -> "T10DbStructureImportVault";
                        default -> "T10DbStructureImportConfiguration";
                    }))
                    .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "upload"))
                    .confirm(translate("T10DbStructureImportConfirmTitle"), translate("T10DbStructureImportConfirmText"),
                            translate("T10ButtonConfirm"), translate("T10ButtonCancel"))
                    .messages(translate("T10DbStructureImportLoaded"), translate("T10DbStructureImportRefused"), null)
                    .build());
            form.add(status);
        }
        view.add(form);

        FormComponent buttons = new FormComponent();
        buttons.add(new ButtonRow(buttonBlue, new Button(translate("T10DbStructureContinue"), event -> {
            ImportSet set = importSet;
            if (set != null && !set.isEmpty() && !set.complete()) {
                new SnackBar(translate("T10DbStructureImportIncomplete"), SnackBar.Type.ERROR).show();
                return;
            }
            panel.navigateNext();
        })));
        buttons.add(new ButtonRow(buttonGrey, new Button(translate("T10DbStructureImportClear"), event -> {
            boolean given = importGiven();
            closeImport();
            statuses.forEach((one, span) -> span.setText(importStatus(one)));
            importChanged(given);
            new SnackBar(translate("T10DbStructureImportCleared"), SnackBar.Type.SUCCESS).show();
        })));
        view.add(buttons);
        return view;
    }

    private String importStatus(DbStore store) {
        ImportSet set = importSet;
        Optional<ImportSet.Entry> entry = set == null ? Optional.empty() : set.entry(store);
        if (entry.isEmpty()) {
            return translate("T10DbStructureImportNone");
        }
        ExportHeader header = entry.get().header();
        return entry.get().fileName() + " — " + translate("T10DbStructureImportSet") + " " + header.setId() + " — "
                + translate("T10DbStructureImportFrom") + " " + header.installationId() + " — " + header.created()
                + " — " + entry.get().rows() + " " + translate("T10DbStructureImportRows");
    }

    private boolean importGiven() {
        ImportSet set = importSet;
        return set != null && !set.isEmpty();
    }

    private ImportSet openImport() {
        if (importSet == null) {
            importSet = ImportSet.create();
        }
        return importSet;
    }

    private void closeImport() {
        ImportSet set = importSet;
        importSet = null;
        if (set != null) {
            set.close();
        }
    }

    /**
     * An import given or withdrawn changes what each database's view offers: what they had chosen is
     * chosen again.
     */
    private void importChanged(boolean wasGiven) {
        if (wasGiven != importGiven()) {
            planned.clear();
            takeOther = false;
        }
        storeRefreshers.values().forEach(Runnable::run);
    }

    // ===== One database =====

    private Component storeView(DbStore store) {
        VerticalLayout view = new VerticalLayout();
        view.setPadding(false);
        DbPlace place = current.get(store);
        view.add(DbPlaceText.callout(Tone.NEUTRAL, translate("T10DbStructureCurrent"),
                text.describe(store, place, databases.get(store))));
        Div importNote = new Div();
        importNote.setWidthFull();
        view.add(importNote);
        // The names it opens written in: a blank one would read as this instance's new one.
        DbConfig initial = place.isSupplied() ? DbConfig.h2Local()
                : DbManager.withEffectiveNames(store, place.config()).withPassword(null);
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
        Button skip = new Button(translate("T10DbStructureSkip"), event -> {
            planned.remove(store);
            outcome.removeAll();
            panel.navigateNext();
        });
        buttons.add(new ButtonRow(buttonGrey, skip));
        view.add(buttons);

        Runnable refresh = () -> {
            boolean importing = importGiven();
            // An import replaces the three: none is left as it is.
            skip.setEnabled(!importing);
            importNote.removeAll();
            if (importing) {
                importNote.add(DbPlaceText.callout(Tone.INFO, null, translate("T10DbStructureImportGiven")));
            }
            if (!planned.containsKey(store)) {
                outcome.removeAll();
            }
        };
        storeRefreshers.put(store, refresh);
        refresh.run();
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
        boolean importing = importGiven();
        DbPlace place = current.get(store);
        if (!importing && !place.isSupplied() && DbManager.withEffectiveNames(store, target)
                .equals(DbManager.withEffectiveNames(store, place.config()))) {
            new SnackBar(translate("T10DbStructureSameTarget"), SnackBar.Type.ERROR).show();
            return;
        }
        if (importing) {
            try {
                importSet.requireEngine(store, DbEngine.of(target.type()));
            } catch (IllegalStateException refused) {
                new SnackBar(translate("T10DbStructureImportNotSuitable") + " " + refused.getMessage(),
                        SnackBar.Type.ERROR).show();
                return;
            }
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
            found = StructureMoves.inspect(store, target, current);
        } catch (SQLException | RuntimeException e) {
            // What the server said stays in the log: the screen would otherwise probe the network.
            LogAPI.warn("DbStructureWizard", "[T10] Database '" + store.name() + "': the target could not be read: "
                    + e.getMessage());
            new SnackBar(translate("T10DbStructureInspectFailed") + " " + inspectFailure(e), SnackBar.Type.ERROR).show();
            return;
        }
        DbPlace next = DbPlace.internal(target, DbPlace.Origin.SCREEN);
        if (importing) {
            planned.put(store, new StructureMoves.Planned(next, DbMove.Content.IMPORT, found.instance()));
            outcome.add(switch (found.held()) {
                case EMPTY -> DbPlaceText.callout(Tone.SUCCESS, null, translate("T10DbStructureHeldEmptyImport"));
                case SAME_DATABASE, OLDER_DATABASE ->
                        DbPlaceText.callout(Tone.WARNING, null, translate("T10DbStructureHeldReplaced"));
                case OTHER_INSTANCE -> DbPlaceText.callout(Tone.WARNING, null,
                        translate("T10DbStructureHeldOtherImport") + " " + found.instance());
            });
            panel.navigateNext();
            return;
        }
        switch (found.held()) {
            case SAME_DATABASE -> {
                planned.put(store, new StructureMoves.Planned(next, DbMove.Content.KEEP, found.instance()));
                outcome.add(DbPlaceText.callout(Tone.SUCCESS, null, translate("T10DbStructureHeldSame")));
                panel.navigateNext();
            }
            case OTHER_INSTANCE -> {
                planned.put(store, new StructureMoves.Planned(next, DbMove.Content.KEEP, found.instance()));
                outcome.add(DbPlaceText.callout(Tone.WARNING, null, translate("T10DbStructureHeldOther") + " "
                        + found.instance()));
                panel.navigateNext();
            }
            case OLDER_DATABASE -> outcome.add(DbPlaceText.callout(Tone.ERROR, null, translate("T10DbStructureHeldOlder")));
            case EMPTY -> confirmEmpty(store, next);
        }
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
        ExportHeader.SetMark set = importGiven() ? importSet.mark() : null;
        if (set != null) {
            lines.add(translate("T10DbStructureSummaryImport") + " " + set.setId() + " — "
                    + translate("T10DbStructureImportFrom") + " " + set.installationId() + " — " + set.created());
        }
        view.add(DbPlaceText.callout(Tone.NEUTRAL, translate("T10DbStructureSummaryTitle"), String.join("\n", lines)));
        Div planBox = new Div();
        planBox.setWidthFull();
        view.add(planBox);
        renderPlan(planBox, set);
        return view;
    }

    /** The move the views make — its switch first, when it takes another instance's databases. */
    private void renderPlan(Div planBox, @Nullable ExportHeader.SetMark set) {
        planBox.removeAll();
        validated = null;
        if (StructureMoves.takesOther(instance, planned)) {
            planBox.add(takeOtherSwitch(planBox, set));
        } else {
            takeOther = false;
        }
        StructureMoves.Plan plan = StructureMoves.plan(instance, planned, set, takeOther, System.currentTimeMillis());
        if (plan.problem() != null) {
            planBox.add(DbPlaceText.callout(plan.problem() == StructureMoves.PlanProblem.NOTHING_MOVED ? Tone.INFO : Tone.ERROR,
                    null, translate(switch (plan.problem()) {
                        case NOTHING_MOVED -> "T10DbStructurePlanNothing";
                        case INSTANCES_MIXED -> "T10DbStructurePlanMixed";
                        case IMPORT_INCOMPLETE -> "T10DbStructurePlanImportIncomplete";
                        case OTHER_INSTANCE_NOT_CHOSEN -> "T10DbStructurePlanTakeOther";
                    })));
            return;
        }
        // The files may have changed since a view was tested: each still suits its target.
        for (DbStore store : plan.move().imports()) {
            try {
                importSet.requireEngine(store, DbEngine.of(plan.move().get(store).place().config().type()));
            } catch (IllegalStateException refused) {
                planBox.add(DbPlaceText.callout(Tone.ERROR, null, translate("T10DbStructureImportNotSuitable") + " "
                        + refused.getMessage()));
                return;
            }
        }
        validated = plan.move();
        planBox.add(DbPlaceText.callout(Tone.INFO, null, translate("T10DbStructureSummaryHelp")));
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
        planBox.add(keyBox, finishBox);
    }

    /**
     * The switch that lets the move take another instance's databases — off by default, turned on
     * after a confirmation naming them (decisions 36 and 42).
     */
    private Component takeOtherSwitch(Div planBox, @Nullable ExportHeader.SetMark set) {
        String others = planned.values().stream()
                .map(StructureMoves.Planned::heldInstance)
                .filter(held -> held != null && !held.equals(instance))
                .distinct().collect(Collectors.joining(", "));
        FormComponent box = new FormComponent(LabelPosition.ASIDE);
        Checkbox toggle = new Checkbox(takeOther);
        // Chosen before the key: once the key is given, the move no longer changes.
        toggle.setReadOnly(rescueKey != null);
        toggle.addValueChangeListener(event -> {
            if (!event.isFromClient()) {
                return;
            }
            if (!event.getValue()) {
                takeOther = false;
                renderPlan(planBox, set);
                return;
            }
            ConfirmDialog dialog = new ConfirmDialog();
            dialog.setHeader(translate("T10DbStructureTakeOtherConfirmTitle"));
            dialog.setText(translate("T10DbStructureTakeOtherConfirmText") + " " + others);
            dialog.setConfirmText(translate("T10DbStructureTakeOtherConfirm"));
            dialog.setConfirmButtonTheme("error primary");
            dialog.setCancelText(translate("T10ButtonCancel"));
            dialog.setCancelable(true);
            dialog.addConfirmListener(confirmed -> {
                takeOther = true;
                AdminAuditLogger.log(adminIdUser, realmId, "db.structure.takeOther", "instances=" + others);
                renderPlan(planBox, set);
            });
            dialog.addCancelListener(cancelled -> toggle.setValue(false));
            dialog.open();
        });
        box.add(new ToggleButtonRow(translate("T10DbStructureTakeOther"), translate("T10DbStructureTakeOtherHelp")
                + " " + others, toggle));
        return box;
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

    /** The passphrase of the backup archive and its format; all filled, the one action is offered. */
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
     * The one action: the rescue key spent, the backup archive of the three databases as they are
     * written to the download as it is made, the set imported deposited, then the move validated for
     * the next restart. Anything failing abandons the move: nothing waits.
     */
    private void exportAndInitialise(DownloadEvent event, Div finishBox) throws IOException {
        UI ui = event.getUI();
        DbMove move = validated;
        ArchiveFormat format = chosenFormat;
        String passphrase = chosenPassphrase;
        String key = rescueKey;
        ImportSet set = importSet;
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
            event.setFileName(T10Archive.fileName(T10Archive.BACKUP_PREFIX, format, Instant.now()));
            event.setContentType(format.mediaType());
            ExportHeader.SetMark backup;
            try (OutputStream out = event.getOutputStream()) {
                backup = StructureMoves.prepare(AppContext.get()::getDatabaseTransferService, move,
                        move.importSet() != null ? set : null, format, archivePassphrase, out);
            }
            StructureMoves.arm(move);
            AdminAuditLogger.log(adminIdUser, realmId, "db.structure.move", describe(move) + ", format=" + format
                    + ", backupSet=" + backup.setId());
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
                exporting.set(false);
                // Deposited, or abandoned: the files given are no longer needed.
                closeImport();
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
                + ", instance=" + move.installationId() + ", validatedOn=" + move.validatedOn()
                + (move.importSet() != null ? ", set=" + move.importSet() : "")
                + (move.takesOther() ? ", takesOther" : "");
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
