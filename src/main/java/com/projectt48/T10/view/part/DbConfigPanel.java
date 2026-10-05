package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbEngine;
import com.projectt48.T10.db.DbIdentity;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbSeparation;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.PendingRestore;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.*;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.slider.IntegerSlider;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.*;

/**
 * Admin/diagnostic form: changes WHERE one of T10's databases is — a local H2 file, a remote H2
 * server (TCP), or a remote PostgreSQL server — see DbTargetConfigStore/
 * AppLifecycleObserver#effectiveDbTarget.
 */
public class DbConfigPanel extends Composite<VerticalLayout> {

    private static final int DEFAULT_POSTGRES_PORT = 5432;
    private static final int DEFAULT_H2_REMOTE_PORT = 9092;
    private static final int POOL_SIZE_MAX = 100;
    private static final int POOL_TIMEOUT_MIN_MS = 10_000;
    private static final int POOL_TIMEOUT_MAX_MS = 50_000;

    private final String realmId;
    private final VaadinSession session;
    private final DbStore store;

    public DbConfigPanel(DbStore store) {
        this.store = store;
        this.realmId = AppContext.get().getDefaultRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);
        Rules rules = new Rules();

        formContainer.add(rules.createTitle(translate(labelKey(store))));

        DbManager dbManager = AppContext.get().getDatabases().get(store);
        if (dbManager.isSuppliedByApplication()) {
            formContainer.add(rules.createRuleLabelLeft(translate("T10DataBaseSuppliedByApplication")),
                    rules.createBoldSpan(dbManager.engineDescription()));
            getContent().add(formContainer);
            return;
        }
        DbConfig current = dbManager.describedConfig().orElseGet(DbConfig::h2Local);

        Select<DatabaseType> typeSelect = new Select<>();
        typeSelect.setItems(DatabaseType.values());
        typeSelect.setValue(current.type());
        formContainer.add(new SelectRow<>(translate("T10DataBaseTypeLabel"), translate("T10DataBaseTypeHelp"), typeSelect));

        // --- H2_REMOTE / POSTGRESQL_REMOTE fields (shared) ---
        // Ids carry the store: the three blocks share one page.
        TextField hostField = new TextField();
        hostField.setId("dbHost-" + store.name());
        hostField.setWidthFull();
        hostField.setPlaceholder(translate("T10DataBaseHostPlaceholder"));
        hostField.setValue(current.host() != null ? current.host() : "");
        TextFieldRow hostRow = new TextFieldRow(translate("T10DataBaseHostLabel"), hostField);

        NumberField portField = new NumberField();
        portField.setId("dbPort-" + store.name());
        portField.setValue((double) current.port());
        portField.setWidthFull();
        NumberFieldRow portRow = new NumberFieldRow(translate("T10DataBasePortLabel"), portField);

        TextField databaseField = new TextField();
        databaseField.setId("dbDatabase-" + store.name());
        databaseField.setWidthFull();
        databaseField.setValue(current.database() != null ? current.database() : "");
        TextFieldRow databaseNameRow = new TextFieldRow(translate("T10DataBaseNameLabel"), databaseField);
        databaseField.setHelperText(translate("T10DataBaseNameHelp"));

        TextField schemaField = new TextField();
        schemaField.setId("dbSchema-" + store.name());
        schemaField.setWidthFull();
        schemaField.setValue(current.schema() != null ? current.schema() : "");
        schemaField.setHelperText(translate("T10DataBaseSchemaHelp"));
        TextFieldRow schemaRow = new TextFieldRow(translate("T10DataBaseSchemaLabel"), schemaField);

        TextField userField = new TextField();
        userField.setId("dbUser-" + store.name());
        userField.setValue(current.user() != null ? current.user() : "");
        userField.setWidthFull();
        TextFieldRow userRow = new TextFieldRow(translate("T10DataBaseUserLabel"), userField);

        // Starts empty: pre-filling it sent the database password to the browser.
        PasswordField passwordField = new PasswordField();
        passwordField.setId("dbPassword-" + store.name());
        passwordField.setWidthFull();
        PasswordFieldRow passwordRow = new PasswordFieldRow(translate("T10DataBasePasswordLabel"), translate("T10DataBasePasswordKeepHelp"), passwordField);

        TextArea parametersArea = new TextArea();
        parametersArea.setId("dbParameters-" + store.name());
        parametersArea.setWidthFull();
        parametersArea.setValue(formatParameters(current.parameters()));
        TextAreaRow parametersRow = new TextAreaRow(translate("T10DataBaseParametersLabel"), translate("T10DataBaseParametersHelp"), parametersArea);

        IntegerSlider poolMaximum = new IntegerSlider(1, POOL_SIZE_MAX);
        poolMaximum.setId("poolMaximum-" + store.name());
        poolMaximum.setWidthFull();
        poolMaximum.setValue(clamp(current.poolMaximumSize(), 1, POOL_SIZE_MAX));
        AnonymousRow poolMaximumRow = new AnonymousRow(translate("T10DataBasePoolMaximumLabel"), poolMaximum);

        // From 0: the default keeps 2 connections open, which a slider starting at 5 could not
        // show.
        IntegerSlider poolMinimumIdle = new IntegerSlider(0, POOL_SIZE_MAX);
        poolMinimumIdle.setId("poolMinimumIdle-" + store.name());
        poolMinimumIdle.setWidthFull();
        poolMinimumIdle.setValue(clamp(current.poolMinimumIdle(), 0, POOL_SIZE_MAX));
        AnonymousRow poolMinimumIdleRow = new AnonymousRow(translate("T10DataBasePoolMinimumIdleLabel"), poolMinimumIdle);

        IntegerSlider poolTimeout = new IntegerSlider(POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS);
        poolTimeout.setId("poolTimeout-" + store.name());
        poolTimeout.setWidthFull();
        poolTimeout.setValue(clamp(current.poolConnectionTimeoutMs(), POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS));
        AnonymousRow poolTimeoutRow = new AnonymousRow(translate("T10DataBasePoolTimeoutLabel"), poolTimeout);

        Component[] remoteRows = {hostRow, portRow, databaseNameRow, schemaRow, userRow, passwordRow, parametersRow};
        setVisible(current.type() != DatabaseType.H2_LOCAL, remoteRows);

        formContainer.add(hostRow);
        formContainer.add(portRow);
        formContainer.add(databaseNameRow);
        formContainer.add(schemaRow);
        formContainer.add(poolMaximumRow);
        formContainer.add(poolMinimumIdleRow);
        formContainer.add(poolTimeoutRow);
        formContainer.add(userRow);
        formContainer.add(passwordRow);
        formContainer.add(parametersRow);

        Button testButton = new Button(translate("T10ButtonTest"));
        Button saveButton = new Button(translate("T10DataBaseSaveButton"));
        saveButton.setEnabled(false);

        typeSelect.addValueChangeListener(e -> {
            setVisible(typeSelect.getValue() != DatabaseType.H2_LOCAL, remoteRows);
            if (typeSelect.getValue() == DatabaseType.POSTGRESQL_REMOTE) {
                portField.setValue((double) DEFAULT_POSTGRES_PORT);
            } else if (typeSelect.getValue() == DatabaseType.H2_REMOTE) {
                portField.setValue((double) DEFAULT_H2_REMOTE_PORT);
            }
            saveButton.setEnabled(false);
        });

        // Any field edit invalidates the last successful test
        Runnable invalidateTest = () -> saveButton.setEnabled(false);
        hostField.addValueChangeListener(e -> invalidateTest.run());
        portField.addValueChangeListener(e -> invalidateTest.run());
        databaseField.addValueChangeListener(e -> invalidateTest.run());
        schemaField.addValueChangeListener(e -> invalidateTest.run());
        userField.addValueChangeListener(e -> invalidateTest.run());
        passwordField.addValueChangeListener(e -> invalidateTest.run());
        parametersArea.addValueChangeListener(e -> invalidateTest.run());

        testButton.addClickListener(event -> {
            Map<String, String> parameters = parseParameters(parametersArea.getValue());
            if (parameters == null) {
                return;
            }
            String problem = targetProblem(typeSelect.getValue(), hostField.getValue(), databaseField.getValue(),
                    schemaField.getValue(), parameters);
            if (problem != null) {
                new SnackBar(problem, SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            String password = effectivePassword(passwordField, current);
            DbConnectivityTester.Result result = switch (typeSelect.getValue()) {
                case POSTGRESQL_REMOTE -> testRemoteFields(typeSelect.getValue(), hostField, portField, databaseField,
                        userField, password, parameters, DbConnectivityTester::testPostgres);
                case H2_REMOTE -> testRemoteFields(typeSelect.getValue(), hostField, portField, databaseField,
                        userField, password, parameters, DbConnectivityTester::testH2Remote);
                case H2_LOCAL ->
                    // T10's own file for this database, already guaranteed usable
                        new DbConnectivityTester.Result(true, translate("T10DataBaseUsingDefault"));
            };

            new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
            saveButton.setEnabled(result.success());
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton));

        saveButton.addClickListener(event -> {
            boolean remote = typeSelect.getValue() != DatabaseType.H2_LOCAL;
            Map<String, String> parameters = remote ? parseParameters(parametersArea.getValue()) : Map.of();
            if (parameters == null) {
                return;
            }
            String problem = targetProblem(typeSelect.getValue(), hostField.getValue(), databaseField.getValue(),
                    schemaField.getValue(), parameters);
            if (problem != null) {
                new SnackBar(problem, SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            DbConfig config = DbConfig.update(
                    typeSelect.getValue(),
                    hostField.getValue(),
                    portField.getValue() != null ? portField.getValue().intValue() : 0,
                    userField.getValue(),
                    effectivePassword(passwordField, current),
                    // Minimum idle first, then maximum: the order update() takes them in.
                    poolMinimumIdle.getValue(),
                    poolMaximum.getValue(),
                    poolTimeout.getValue())
                    .withParameters(parameters)
                    .withDatabase(remote ? blankToNull(databaseField.getValue()) : null)
                    .withSchema(remote ? blankToNull(schemaField.getValue()) : null);
            DbStore shared = sharedWith(config);
            if (shared != null) {
                new SnackBar(translate("T10DataBaseSeparationRefused") + " « " + translate(labelKey(shared)) + " ».",
                        SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            try {
                // A restore waiting for this database was checked against the engine it has now: it
                // has to suit the one this target gives it, or the restart sets it aside.
                PendingRestore.requireDepositSuits(AppContext.get().getDatabaseTransferService(store),
                        DbEngine.of(config.type()));
            } catch (IllegalStateException refused) {
                new SnackBar(translate("T10DataBaseTargetBlockedByRestore") + " " + refused.getMessage(),
                        SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            try {
                DbTargetConfigStore.saveTempo(store, config);
            } catch (IllegalArgumentException refused) {
                // DbTargetRules, checked once more where the target is written.
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.save",
                    "store=" + store.name() + ", type=" + typeSelect.getValue() + ", host=" + hostField.getValue()
                            + ", port=" + portField.getValue() + ", database=" + config.database()
                            + ", schema=" + config.schema()
                            // Names only: the trail records what changed, not the values.
                            + ", parameters=" + parameters.keySet());
            new SnackBar(translate("T10DataBaseSavedRestart"), SnackBar.Type.SUCCESS).show();
            saveButton.setEnabled(false);
        });

        Button resetButton = new Button(translate("T10DataBaseResetHostDefault"));
        resetButton.addClickListener(event -> {
            DbTargetConfigStore.clear(store);
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.reset",
                    "store=" + store.name() + ", reverted to host default");
            new SnackBar(translate("T10DataBaseClearedRestart"), SnackBar.Type.SUCCESS).show();
        });
        formContainer.add(new ButtonRow(buttonRed, saveButton));
        formContainer.add(new ButtonRow(buttonGrey, resetButton));

        getContent().add(formContainer);
    }

    /** The translation key naming one of T10's databases: T10DataBaseStoreAccounts… */
    static String labelKey(DbStore store) {
        return "T10DataBaseStore" + Character.toUpperCase(store.name().charAt(0)) + store.name().substring(1);
    }

    /**
     * What is wrong with a remote target before anything connects to it, in the visitor's language
     * — or null.
     */
    private String targetProblem(DatabaseType type, String host, String database, String schema,
                                 Map<String, String> parameters) {
        if (type == null || type == DatabaseType.H2_LOCAL) {
            return null;
        }
        if (!DbTargetRules.isValidHost(host)) {
            return translate("T10DataBaseHostInvalid");
        }
        if (!DbTargetRules.isValidDatabaseName(database)) {
            return translate("T10DataBaseNameInvalid");
        }
        if (!DbTargetRules.isValidSchema(schema)) {
            return translate("T10DataBaseSchemaInvalid");
        }
        Set<String> refused = DbTargetRules.refusedParameters(type, parameters);
        return refused.isEmpty() ? null : translate("T10DataBaseParameterNotAllowed") + " " + String.join(", ", refused);
    }

    /**
     * The other T10 database this target would share a place, a login or a password with at the
     * next start — null when none.
     */
    private DbStore sharedWith(DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            return null;
        }
        DbIdentity mine = DbManager.identityOf(store, config);
        T10Databases databases = AppContext.get().getDatabases();
        for (DbStore other : T10Databases.STORES) {
            if (other.equals(store)) {
                continue;
            }
            Optional<DbConfig> next = DbTargetConfigStore.next(other)
                    .or(() -> databases.get(other).describedConfig());
            if (next.isPresent() && next.get().type() != DatabaseType.H2_LOCAL
                    && DbSeparation.conflict(mine, DbManager.identityOf(other, next.get())) != null) {
                return other;
            }
        }
        return null;
    }

    private DbConnectivityTester.Result testRemoteFields(DatabaseType type, TextField hostField, NumberField portField,
                                                         TextField databaseField, TextField userField,
                                                         String password, Map<String, String> parameters,
                                                         RemoteTester tester) {
        if (hostField.isEmpty() || userField.isEmpty()) {
            return new DbConnectivityTester.Result(false, translate("T10DataBaseHostUserRequired"));
        }
        if (portField.getValue() == null) {
            return new DbConnectivityTester.Result(false, translate("T10DataBasePortNumber"));
        }
        // NumberField holds a Double.
        int port = portField.getValue().intValue();
        // The database T10 will open: the one typed, else its default for this database (DbManager)
        DbConfig typed = DbConfig.update(type, hostField.getValue(), port, userField.getValue(), null,
                0, 1, POOL_TIMEOUT_MIN_MS).withDatabase(blankToNull(databaseField.getValue()));
        return tester.test(hostField.getValue(), port, DbManager.databaseOf(store, typed), userField.getValue(),
                password, parameters);
    }

    /**
     * The typed password, or — field left empty — the one in use, which the field never received.
     */
    private static String effectivePassword(PasswordField passwordField, DbConfig current) {
        return passwordField.isEmpty() ? current.password() : passwordField.getValue();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /** One {@code key=value} per line, blank lines ignored. */
    private Map<String, String> parseParameters(String text) {
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String rawLine : (text == null ? "" : text).split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            int separator = line.indexOf('=');
            String key = (separator > 0) ? line.substring(0, separator).trim() : "";
            if (key.isEmpty()) {
                new SnackBar(translate("T10DataBaseParametersInvalid") + " " + line, SnackBar.Type.ERROR).show();
                return null;
            }
            if (key.toLowerCase(Locale.ROOT).contains("password")) {
                new SnackBar(translate("T10DataBaseParametersPasswordRefused") + " " + key, SnackBar.Type.ERROR).show();
                return null;
            }
            parameters.put(key, line.substring(separator + 1).trim());
        }
        return parameters;
    }

    private static String formatParameters(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("\n"));
    }

    /**
     * Keeps a stored value inside a slider's range — setting one outside it would fail, and a value
     * configured in code can be anything.
     */
    private static int clamp(long value, int min, int max) {
        return (int) Math.max(min, Math.min(max, value));
    }

    private static void setVisible(boolean visible, Component... rows) {
        for (Component row : rows) {
            row.setVisible(visible);
        }
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }

    @FunctionalInterface
    private interface RemoteTester {
        DbConnectivityTester.Result test(String host, int port, String database, String user, String password,
                                         Map<String, String> parameters);
    }
}
