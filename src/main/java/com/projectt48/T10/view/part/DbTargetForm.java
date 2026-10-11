package com.projectt48.T10.view.part;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.AnonymousRow;
import com.projectt48.vaadinUi.components.form.row.NumberFieldRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.form.row.TextAreaRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.slider.IntegerSlider;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.component.textfield.TextField;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The new target of one database, on the structure screen: T10's local file, an H2 server or a
 * PostgreSQL server, who reaches it and its pool — read back once checked against what T10 accepts
 * (DbTargetRules), and its connection tried.
 */
final class DbTargetForm extends Composite<FormComponent> {

    private static final int DEFAULT_POSTGRES_PORT = 5432;
    private static final int DEFAULT_H2_REMOTE_PORT = 9092;
    private static final int POOL_SIZE_MAX = 100;
    private static final int POOL_TIMEOUT_MIN_MS = 10_000;
    private static final int POOL_TIMEOUT_MAX_MS = 50_000;

    private final DbStore store;
    private final Function<String, String> translate;
    private final Select<DatabaseType> typeSelect = new Select<>();
    private final TextField hostField = new TextField();
    private final NumberField portField = new NumberField();
    private final TextField databaseField = new TextField();
    private final TextField schemaField = new TextField();
    private final TextField userField = new TextField();
    // Starts empty: the password in use is never sent to the browser.
    private final PasswordField passwordField = new PasswordField();
    private final TextArea parametersArea = new TextArea();
    private final IntegerSlider poolMaximum = new IntegerSlider(1, POOL_SIZE_MAX);
    // From 0: the default keeps 2 connections open, which a slider starting higher could not show.
    private final IntegerSlider poolMinimumIdle = new IntegerSlider(0, POOL_SIZE_MAX);
    private final IntegerSlider poolTimeout = new IntegerSlider(POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS);

    /** @param initial what the form shows first: the target in force, its password left out */
    DbTargetForm(DbStore store, DbConfig initial, Function<String, String> translate) {
        this.store = store;
        this.translate = translate;
        FormComponent form = getContent();

        typeSelect.setItems(DatabaseType.values());
        typeSelect.setValue(initial.type());
        form.add(new SelectRow<>(translate.apply("T10DataBaseTypeLabel"), translate.apply("T10DataBaseTypeHelp"), typeSelect));

        // Ids carry the store: the three views share one page.
        hostField.setId("structureHost-" + store.name());
        hostField.setWidthFull();
        hostField.setPlaceholder(translate.apply("T10DataBaseHostPlaceholder"));
        hostField.setValue(initial.host() != null ? initial.host() : "");
        TextFieldRow hostRow = new TextFieldRow(translate.apply("T10DataBaseHostLabel"), hostField);

        portField.setId("structurePort-" + store.name());
        portField.setWidthFull();
        portField.setValue((double) initial.port());
        NumberFieldRow portRow = new NumberFieldRow(translate.apply("T10DataBasePortLabel"), portField);

        databaseField.setId("structureDatabase-" + store.name());
        databaseField.setWidthFull();
        // The prefix of the instance is shown before the field, not in it (decision 47).
        databaseField.setValue(withoutPrefix(initial.type() == DatabaseType.H2_REMOTE, initial.database()));
        databaseField.setHelperText(translate.apply("T10DataBaseNameHelp"));
        TextFieldRow databaseRow = new TextFieldRow(translate.apply("T10DataBaseNameLabel"), databaseField);

        schemaField.setId("structureSchema-" + store.name());
        schemaField.setWidthFull();
        schemaField.setValue(withoutPrefix(initial.type() == DatabaseType.POSTGRESQL_REMOTE, initial.schema()));
        schemaField.setHelperText(translate.apply("T10DataBaseSchemaHelp"));
        TextFieldRow schemaRow = new TextFieldRow(translate.apply("T10DataBaseSchemaLabel"), schemaField);

        userField.setId("structureUser-" + store.name());
        userField.setWidthFull();
        userField.setValue(initial.user() != null ? initial.user() : "");
        TextFieldRow userRow = new TextFieldRow(translate.apply("T10DataBaseUserLabel"), userField);

        passwordField.setId("structurePassword-" + store.name());
        passwordField.setWidthFull();
        PasswordFieldRow passwordRow = new PasswordFieldRow(translate.apply("T10DataBasePasswordLabel"),
                translate.apply("T10DbStructurePasswordHelp"), passwordField);

        parametersArea.setId("structureParameters-" + store.name());
        parametersArea.setWidthFull();
        parametersArea.setValue(formatParameters(initial.parameters()));
        TextAreaRow parametersRow = new TextAreaRow(translate.apply("T10DataBaseParametersLabel"),
                translate.apply("T10DataBaseParametersHelp"), parametersArea);

        poolMaximum.setWidthFull();
        poolMaximum.setValue(clamp(initial.poolMaximumSize(), 1, POOL_SIZE_MAX));
        poolMinimumIdle.setWidthFull();
        poolMinimumIdle.setValue(clamp(initial.poolMinimumIdle(), 0, POOL_SIZE_MAX));
        poolTimeout.setWidthFull();
        poolTimeout.setValue(clamp(initial.poolConnectionTimeoutMs(), POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS));

        Component[] remoteRows = {hostRow, portRow, databaseRow, schemaRow, userRow, passwordRow, parametersRow};
        setVisible(initial.type() != DatabaseType.H2_LOCAL, remoteRows);
        form.add(remoteRows);
        form.add(new AnonymousRow(translate.apply("T10DataBasePoolMaximumLabel"), poolMaximum));
        form.add(new AnonymousRow(translate.apply("T10DataBasePoolMinimumIdleLabel"), poolMinimumIdle));
        form.add(new AnonymousRow(translate.apply("T10DataBasePoolTimeoutLabel"), poolTimeout));

        showDefaultNames(initial.type());
        typeSelect.addValueChangeListener(event -> {
            setVisible(event.getValue() != DatabaseType.H2_LOCAL, remoteRows);
            showDefaultNames(event.getValue());
            if (event.getValue() == DatabaseType.POSTGRESQL_REMOTE) {
                portField.setValue((double) DEFAULT_POSTGRES_PORT);
            } else if (event.getValue() == DatabaseType.H2_REMOTE) {
                portField.setValue((double) DEFAULT_H2_REMOTE_PORT);
            }
        });
    }

    /**
     * The instance's prefix before the name it applies to on this engine — the schema on PostgreSQL,
     * the database on an H2 server —, and what a blank name becomes in the placeholder.
     */
    private void showDefaultNames(@Nullable DatabaseType type) {
        if (type == null || type == DatabaseType.H2_LOCAL) {
            return;
        }
        DbConfig named = DbManager.withEffectiveNames(store, DbManager.withInstanceNames(store,
                DbConfig.update(type, "host", 1, "user", null, 1, 1, 30_000L)));
        boolean postgres = type == DatabaseType.POSTGRESQL_REMOTE;
        // The prefixed name is held to 63 characters prefix included: the field says what is left.
        TextField prefixedField = postgres ? schemaField : databaseField;
        TextField otherField = postgres ? databaseField : schemaField;
        prefixedField.setMaxLength(DbTargetRules.lengthAfterPrefix());
        otherField.setMaxLength(DbTargetRules.NAME_MAX_LENGTH);
        String remaining = translate.apply("T10DataBaseNameRemaining")
                .replace("{0}", String.valueOf(DbTargetRules.lengthAfterPrefix()))
                .replace("{1}", T10Instance.prefix());
        prefixedField.setHelperText(translate.apply(postgres ? "T10DataBaseSchemaHelp" : "T10DataBaseNameHelp") + " " + remaining);
        otherField.setHelperText(translate.apply(postgres ? "T10DataBaseNameHelp" : "T10DataBaseSchemaHelp"));
        databaseField.setPrefixComponent(postgres ? null : new Span(T10Instance.prefix()));
        databaseField.setPlaceholder(postgres ? named.database() : withoutPrefix(true, named.database()));
        schemaField.setPrefixComponent(postgres ? new Span(T10Instance.prefix()) : null);
        schemaField.setPlaceholder(postgres ? withoutPrefix(true, named.schema()) : named.schema());
    }

    /** The name as the field shows it: its instance's prefix left to the field's prefix. */
    private static String withoutPrefix(boolean prefixedHere, @Nullable String name) {
        if (name == null) {
            return "";
        }
        return prefixedHere && T10Instance.isPrefixed(name) ? name.substring(T10Instance.prefix().length()) : name;
    }

    @Override
    protected FormComponent initContent() {
        return new FormComponent(LabelPosition.ASIDE);
    }

    /** Runs {@code listener} at every change of the form: what a test said no longer holds. */
    void addChangeListener(Runnable listener) {
        typeSelect.addValueChangeListener(event -> listener.run());
        hostField.addValueChangeListener(event -> listener.run());
        portField.addValueChangeListener(event -> listener.run());
        databaseField.addValueChangeListener(event -> listener.run());
        schemaField.addValueChangeListener(event -> listener.run());
        userField.addValueChangeListener(event -> listener.run());
        passwordField.addValueChangeListener(event -> listener.run());
        parametersArea.addValueChangeListener(event -> listener.run());
        poolMaximum.addValueChangeListener(event -> listener.run());
        poolMinimumIdle.addValueChangeListener(event -> listener.run());
        poolTimeout.addValueChangeListener(event -> listener.run());
    }

    /** The target typed, checked as one T10 accepts — null, and said, when it is not. */
    @Nullable DbConfig read() {
        DatabaseType type = typeSelect.getValue();
        if (type == null) {
            return null;
        }
        if (type == DatabaseType.H2_LOCAL) {
            return DbConfig.h2Local().withPool(poolMinimumIdle.getValue(), poolMaximum.getValue(), poolTimeout.getValue());
        }
        Map<String, String> parameters = parseParameters(parametersArea.getValue());
        if (parameters == null) {
            return null;
        }
        if (hostField.isEmpty() || userField.isEmpty()) {
            return refuse(translate.apply("T10DataBaseHostUserRequired"));
        }
        if (portField.getValue() == null) {
            return refuse(translate.apply("T10DataBasePortNumber"));
        }
        // Minimum idle first, then maximum: the order update() takes them in. The name is this
        // instance's, its prefix written in (decision 47) — and checked as it will be recorded.
        DbConfig config = DbManager.withInstanceNames(store, DbConfig.update(type, hostField.getValue().trim(),
                        portField.getValue().intValue(), userField.getValue().trim(), passwordField.getValue(),
                        poolMinimumIdle.getValue(), poolMaximum.getValue(), poolTimeout.getValue())
                .withParameters(parameters)
                .withDatabase(blankToNull(databaseField.getValue()))
                .withSchema(blankToNull(schemaField.getValue())));
        String problem = targetProblem(type, hostField.getValue(), config.database(), config.schema(), parameters);
        return problem == null ? config : refuse(problem);
    }

    /** Tries the connection to {@code config} — T10's local file is always there to be made. */
    DbConnectivityTester.Result test(DbConfig config) {
        return switch (config.type()) {
            case H2_LOCAL -> new DbConnectivityTester.Result(true, "");
            case POSTGRESQL_REMOTE -> DbConnectivityTester.testPostgres(config.host(), config.port(),
                    DbManager.databaseOf(store, config), config.user(), config.password(), config.parameters());
            case H2_REMOTE -> DbConnectivityTester.testH2Remote(config.host(), config.port(),
                    DbManager.databaseOf(store, config), config.user(), config.password(), config.parameters());
        };
    }

    private @Nullable DbConfig refuse(String message) {
        new SnackBar(message, SnackBar.Type.ERROR).show();
        return null;
    }

    /** What is wrong with a server target before anything connects to it — or null. */
    private @Nullable String targetProblem(DatabaseType type, String host, String database, String schema,
                                           Map<String, String> parameters) {
        if (!DbTargetRules.isValidHost(host == null ? null : host.trim())) {
            return translate.apply("T10DataBaseHostInvalid");
        }
        if (DbTargetRules.isTooLong(database) || DbTargetRules.isTooLong(schema)) {
            return translate.apply("T10DataBaseNameRemaining")
                    .replace("{0}", String.valueOf(DbTargetRules.lengthAfterPrefix()))
                    .replace("{1}", T10Instance.prefix());
        }
        if (!DbTargetRules.isValidDatabaseName(blankToNull(database))) {
            return translate.apply("T10DataBaseNameInvalid");
        }
        if (!DbTargetRules.isValidSchema(blankToNull(schema))) {
            return translate.apply("T10DataBaseSchemaInvalid");
        }
        Set<String> refused = DbTargetRules.refusedParameters(type, parameters);
        return refused.isEmpty() ? null : translate.apply("T10DataBaseParameterNotAllowed") + " " + String.join(", ", refused);
    }

    /** One {@code key=value} per line, blank lines ignored — null, and said, when one does not read. */
    private @Nullable Map<String, String> parseParameters(String text) {
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String rawLine : (text == null ? "" : text).split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            int separator = line.indexOf('=');
            String key = (separator > 0) ? line.substring(0, separator).trim() : "";
            if (key.isEmpty()) {
                return refuseParameters(translate.apply("T10DataBaseParametersInvalid") + " " + line);
            }
            if (key.toLowerCase(Locale.ROOT).contains("password")) {
                return refuseParameters(translate.apply("T10DataBaseParametersPasswordRefused") + " " + key);
            }
            parameters.put(key, line.substring(separator + 1).trim());
        }
        return parameters;
    }

    private @Nullable Map<String, String> refuseParameters(String message) {
        new SnackBar(message, SnackBar.Type.ERROR).show();
        return null;
    }

    private static String formatParameters(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("\n"));
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /** Keeps a value inside a slider's range — one set in code can be anything. */
    private static int clamp(long value, int min, int max) {
        return (int) Math.max(min, Math.min(max, value));
    }

    private static void setVisible(boolean visible, Component... rows) {
        for (Component row : rows) {
            row.setVisible(visible);
        }
    }
}
