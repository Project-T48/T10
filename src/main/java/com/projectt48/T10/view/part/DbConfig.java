package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.*;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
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
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.*;

/**
 * Admin/diagnostic form: changes WHERE T10 stores its database — a local H2 file directory, a
 * remote H2 server (TCP), or a remote PostgreSQL server — see DbTargetConfigStore/
 * AppLifecycleObserver#effectiveDbTarget. Covers all three DatabaseType values equally; H2_LOCAL is
 * not a special case relative to the two remote types.
 * <p>
 * Connectivity is always verified FIRST: "Save" stays disabled until "Test connection" has
 * succeeded for the values currently in the fields; editing any field afterward re-disables Save,
 * forcing a fresh test — a bad target here would break the application's next startup entirely,
 * with no live rollback. The connection parameters are part of that test (see
 * DbConnectivityTester).
 * <p>
 * The password in use is never sent to the browser: the field starts empty, and leaving it empty
 * keeps that password.
 * <p>
 * When the application supplies its own DataSource (PrefInitialiseCommon#of), the screen shows it
 * and offers nothing to change: that choice belongs to the application's code, and a target saved
 * here would be ignored at the next start.
 * <p>
 * Saving here does NOT reconfigure the running application — AppContext's dbManager is fixed at
 * startup and immutable (see its field javadoc). The new target takes effect on the NEXT restart.
 * <p>
 * Not tied to any single realm (this is host-wide DB config, not per-realm) — labels are
 * translated via the default realm's bundle (see AppContext#getDefaultRealmId).
 */
public class DbConfig extends Composite<VerticalLayout> {

    private static final int DEFAULT_POSTGRES_PORT = 5432;
    private static final int DEFAULT_H2_REMOTE_PORT = 9092;
    private static final int POOL_SIZE_MAX = 100;
    private static final int POOL_TIMEOUT_MIN_MS = 10_000;
    private static final int POOL_TIMEOUT_MAX_MS = 50_000;

    private final String realmId;
    private final VaadinSession session;

    public DbConfig() {
        this.realmId = AppContext.get().getDefaultRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();
        Rules rules = new Rules();

        formContainer.add(rules.createTitle(translate("T10DataBaseConfigTitle")));

        AccountDbManager dbManager = AppContext.get().getDbManager();
        if (dbManager.isSuppliedByApplication()) {
            formContainer.add(rules.createRuleLabelLeft(translate("T10DataBaseSuppliedByApplication")),
                    rules.createBoldSpan(dbManager.engineDescription()));
            getContent().add(formContainer);
            return;
        }
        AccountDbConfig current = dbManager.describedConfig().orElseGet(AccountDbConfig::h2Local);

        Select<DatabaseType> typeSelect = new Select<>();
        typeSelect.setItems(DatabaseType.values());
        typeSelect.setValue(current.type());
        formContainer.add(new SelectRow<>(translate("T10DataBaseTypeLabel"), translate("T10DataBaseTypeHelp"), typeSelect, true));


        // --- H2_REMOTE / POSTGRESQL_REMOTE fields (shared) ---
        TextField hostField = new TextField();
        hostField.setId("dbHost");
        hostField.setWidthFull();
        hostField.setPlaceholder(translate("T10DataBaseHostPlaceholder"));
        hostField.setValue(current.host() != null ? current.host() : "");
        TextFieldRow hostRow = new TextFieldRow(translate("T10DataBaseHostLabel"), hostField, true);

        NumberField portField = new NumberField();
        portField.setId("dbPort");
        portField.setValue((double) current.port());
        portField.setWidthFull();
        NumberFieldRow portRow = new NumberFieldRow(translate("T10DataBasePortLabel"), portField, true);

        TextField userField = new TextField();
        userField.setId("dbUser");
        userField.setValue(current.user() != null ? current.user() : "");
        userField.setWidthFull();
        TextFieldRow userRow = new TextFieldRow(translate("T10DataBaseUserLabel"), userField, true);

        // Starts empty: pre-filling it sent the database password to the browser.
        PasswordField passwordField = new PasswordField();
        passwordField.setId("dbPassword");
        passwordField.setWidthFull();
        PasswordFieldRow passwordRow = new PasswordFieldRow(translate("T10DataBasePasswordLabel"), translate("T10DataBasePasswordKeepHelp"), passwordField, true);

        TextArea parametersArea = new TextArea();
        parametersArea.setId("dbParameters");
        parametersArea.setWidthFull();
        parametersArea.setValue(formatParameters(current.parameters()));
        TextAreaRow parametersRow = new TextAreaRow(translate("T10DataBaseParametersLabel"), translate("T10DataBaseParametersHelp"), parametersArea, true);

        IntegerSlider poolMaximum = new IntegerSlider(1, POOL_SIZE_MAX);
        poolMaximum.setId("poolMaximum");
        poolMaximum.setWidthFull();
        poolMaximum.setValue(clamp(current.poolMaximumSize(), 1, POOL_SIZE_MAX));
        AnonymousRow poolMaximumRow = new AnonymousRow(translate("T10DataBasePoolMaximumLabel"), poolMaximum, true);

        // From 0: the default keeps 2 connections open, which a slider starting at 5 could not show.
        IntegerSlider poolMinimumIdle = new IntegerSlider(0, POOL_SIZE_MAX);
        poolMinimumIdle.setId("poolMinimumIdle");
        poolMinimumIdle.setWidthFull();
        poolMinimumIdle.setValue(clamp(current.poolMinimumIdle(), 0, POOL_SIZE_MAX));
        AnonymousRow poolMinimumIdleRow = new AnonymousRow(translate("T10DataBasePoolMinimumIdleLabel"), poolMinimumIdle, true);

        IntegerSlider poolTimeout = new IntegerSlider(POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS);
        poolTimeout.setId("poolTimeout");
        poolTimeout.setWidthFull();
        poolTimeout.setValue(clamp(current.poolConnectionTimeoutMs(), POOL_TIMEOUT_MIN_MS, POOL_TIMEOUT_MAX_MS));
        AnonymousRow poolTimeoutRow = new AnonymousRow(translate("T10DataBasePoolTimeoutLabel"), poolTimeout, true);

        // Shown for the type in use, not only after the select is touched: a PostgreSQL target used to
        // open with its host and port hidden.
        setVisible(current.type() != DatabaseType.H2_LOCAL, hostRow, portRow, userRow, passwordRow, parametersRow);

        formContainer.add(hostRow);
        formContainer.add(portRow);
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
            setVisible(typeSelect.getValue() != DatabaseType.H2_LOCAL, hostRow, portRow, userRow, passwordRow, parametersRow);
            if (typeSelect.getValue() == DatabaseType.POSTGRESQL_REMOTE) {
                portField.setValue((double) DEFAULT_POSTGRES_PORT);
            } else if (typeSelect.getValue() == DatabaseType.H2_REMOTE) {
                portField.setValue((double) DEFAULT_H2_REMOTE_PORT);
            }
            saveButton.setEnabled(false);
        });

        // Any field edit invalidates the last successful test — force a fresh one before Save
        // is usable again.
        Runnable invalidateTest = () -> saveButton.setEnabled(false);
        hostField.addValueChangeListener(e -> invalidateTest.run());
        portField.addValueChangeListener(e -> invalidateTest.run());
        userField.addValueChangeListener(e -> invalidateTest.run());
        passwordField.addValueChangeListener(e -> invalidateTest.run());
        parametersArea.addValueChangeListener(e -> invalidateTest.run());

        testButton.addClickListener(event -> {
            Map<String, String> parameters = parseParameters(parametersArea.getValue());
            if (parameters == null) {
                return;
            }
            String problem = targetProblem(typeSelect.getValue(), hostField.getValue(), parameters);
            if (problem != null) {
                new SnackBar(problem, SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            String password = effectivePassword(passwordField, current);
            DbConnectivityTester.Result result = switch (typeSelect.getValue()) {
                case POSTGRESQL_REMOTE ->
                        testRemoteFields(hostField, portField, userField, password, parameters, DbConnectivityTester::testPostgres);
                case H2_REMOTE ->
                        testRemoteFields(hostField, portField, userField, password, parameters, DbConnectivityTester::testH2Remote);
                case H2_LOCAL ->
                    // Blank = T10's own default location, already guaranteed usable — nothing to test.
                        new DbConnectivityTester.Result(true, translate("T10DataBaseUsingDefault"));
            };

            new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
            saveButton.setEnabled(result.success());
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton, false));

        saveButton.addClickListener(event -> {
            boolean remote = typeSelect.getValue() != DatabaseType.H2_LOCAL;
            Map<String, String> parameters = remote ? parseParameters(parametersArea.getValue()) : Map.of();
            if (parameters == null) {
                return;
            }
            String problem = targetProblem(typeSelect.getValue(), hostField.getValue(), parameters);
            if (problem != null) {
                new SnackBar(problem, SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            AccountDbConfig config = AccountDbConfig.update(
                    typeSelect.getValue(),
                    hostField.getValue(),
                    portField.getValue() != null ? portField.getValue().intValue() : 0,
                    userField.getValue(),
                    effectivePassword(passwordField, current),
                    // Minimum idle first, then maximum: the order update() takes them in. They were
                    // passed the other way round, so every save swapped the two.
                    poolMinimumIdle.getValue(),
                    poolMaximum.getValue(),
                    poolTimeout.getValue())
                    .withParameters(parameters);
            try {
                DbTargetConfigStore.saveTempo(config);
            } catch (IllegalArgumentException refused) {
                // DbTargetRules, checked once more where the target is written.
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                saveButton.setEnabled(false);
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.save",
                    "type=" + typeSelect.getValue() + ", host=" + hostField.getValue() + ", port=" + portField.getValue()
                            // Names only: the trail records what changed, not the values.
                            + ", parameters=" + parameters.keySet());
            new SnackBar(translate("T10DataBaseSavedRestart"), SnackBar.Type.SUCCESS).show();
            saveButton.setEnabled(false);
        });

        Button resetButton = new Button(translate("T10DataBaseResetHostDefault"));
        resetButton.addClickListener(event -> {
            DbTargetConfigStore.clear();
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.reset", "reverted to host default");
            new SnackBar(translate("T10DataBaseClearedRestart"), SnackBar.Type.SUCCESS).show();
        });
        formContainer.add(new ButtonRow(buttonRed, saveButton, false));
        formContainer.add(new ButtonRow(buttonGrey, resetButton, false));

        getContent().add(formContainer);
    }

    /**
     * What is wrong with a remote target before anything connects to it, in the visitor's language — or
     * null. The rules DbConnectivityTester and DbTargetConfigStore apply (DbTargetRules), checked here
     * first so the refusal comes out translated.
     */
    private String targetProblem(DatabaseType type, String host, Map<String, String> parameters) {
        if (type == null || type == DatabaseType.H2_LOCAL) {
            return null;
        }
        if (!DbTargetRules.isValidHost(host)) {
            return translate("T10DataBaseHostInvalid");
        }
        Set<String> refused = DbTargetRules.refusedParameters(type, parameters);
        return refused.isEmpty() ? null : translate("T10DataBaseParameterNotAllowed") + " " + String.join(", ", refused);
    }

    private DbConnectivityTester.Result testRemoteFields(TextField hostField, NumberField portField, TextField userField,
                                                         String password, Map<String, String> parameters,
                                                         RemoteTester tester) {
        if (hostField.isEmpty() || userField.isEmpty()) {
            return new DbConnectivityTester.Result(false, translate("T10DataBaseHostUserRequired"));
        }
        if (portField.getValue() == null) {
            return new DbConnectivityTester.Result(false, translate("T10DataBasePortNumber"));
        }
        // NumberField holds a Double. Going through String.valueOf gave "5432.0", which
        // Integer.parseInt always refused — so the test could never pass for a remote database.
        int port = portField.getValue().intValue();
        // T10 always connects to its own fixed database name (CommonDir.T10user) regardless of
        // what's configured here — testing against anything else wouldn't reflect what will
        // actually be used once this config is applied.
        return tester.test(hostField.getValue(), port, CommonDir.dataBaseConfName.getValue(), userField.getValue(), password, parameters);
    }

    /**
     * The typed password, or — field left empty — the one in use, which the field never received.
     */
    private static String effectivePassword(PasswordField passwordField, AccountDbConfig current) {
        return passwordField.isEmpty() ? current.password() : passwordField.getValue();
    }

    /**
     * One {@code key=value} per line, blank lines ignored. Null once the admin has been told what is
     * wrong: a line without a key, or a key that would carry a password — refused by AccountDbConfig
     * too, checked here first so the refusal comes out translated.
     */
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
