package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.*;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.slider.IntegerSlider;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.*;

/**
 * Admin/diagnostic form: changes WHERE T10 stores its database — a local H2 file directory, a
 * remote H2 server (TCP), or a remote PostgreSQL server — see DbTargetConfigStore/
 * AppLifecycleObserver#initialize. Covers all three DatabaseType values equally; H2_LOCAL is not
 * a special case relative to the two remote types.
 * <p>
 * Connectivity is always verified FIRST: "Save" stays disabled until "Test connection" has
 * succeeded for the values currently in the fields; editing any field afterward re-disables Save,
 * forcing a fresh test — a bad target here would break the application's next startup entirely,
 * with no live rollback.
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

    public DbConfig() {
        String realmId = AppContext.get().getDefaultRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        formContainer.add(new Rules().createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseConfigTitle", session)));

        Select<DatabaseType> typeSelect = new Select<>();
        typeSelect.setItems(DatabaseType.values());
        typeSelect.setValue(AppContext.get().getDbManager().getConfig().type());
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseTypeLabel", session), typeSelect, true));


        // --- H2_REMOTE / POSTGRESQL_REMOTE fields (shared) ---
        TextField hostField = new TextField();
        hostField.setId("dbHost");
        hostField.setWidthFull();
        hostField.setPlaceholder(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseHostPlaceholder", session));
        hostField.setValue(AppContext.get().getDbManager().getConfig().host() != null
                ? AppContext.get().getDbManager().getConfig().host() : "");
        TextFieldRow hostRow = new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseHostLabel", session), hostField, true);

        NumberField portField = new NumberField();
        portField.setId("dbPort");
        portField.setValue((double) AppContext.get().getDbManager().getConfig().port());
        portField.setWidthFull();
        NumberFieldRow portRow = new NumberFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBasePortLabel", session), portField, true);

        TextField userField = new TextField();
        userField.setId("dbUser");
        userField.setValue(AppContext.get().getDbManager().getConfig().user()
                != null
                ? AppContext.get().getDbManager().getConfig().user() : "");
        userField.setWidthFull();
        TextFieldRow userRow = new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseUserLabel", session), userField, true);

        PasswordField passwordField = new PasswordField();
        passwordField.setId("dbPassword");
        passwordField.setValue(AppContext.get().getDbManager().getConfig().password()
                != null
                ? AppContext.get().getDbManager().getConfig().password() : "");
        passwordField.setWidthFull();
        PasswordFieldRow passwordRow = new PasswordFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBasePasswordLabel", session), passwordField, true);


        IntegerSlider poolNumber = new IntegerSlider(5, 100);
        poolNumber.setId("poolNumber");
        poolNumber.setWidthFull();
        poolNumber.setValue(AppContext.get().getDbManager().getConfig().poolMaximumSize());
        AnonymousRow poolNumberAnonymousRow = new AnonymousRow("poolNumber",poolNumber,true);

        IntegerSlider poolIde = new IntegerSlider(5, 100);
        poolIde.setId("poolIde");
        poolIde.setWidthFull();
        poolIde.setValue(AppContext.get().getDbManager().getConfig().poolMinimumIdle());
        AnonymousRow poolIdeAnonymousRow = new AnonymousRow("poolIde",poolIde,true);

        IntegerSlider poolTimeOut = new IntegerSlider(10_000, 50_000);
        poolIde.setId("poolNumber");
        poolIde.setWidthFull();
        poolIde.setValue(AppContext.get().getDbManager().getConfig().poolMinimumIdle());
        AnonymousRow poolTimeOutAnonymousRow = new AnonymousRow("poolTimeOut",poolTimeOut,true);

        hostRow.setVisible(false);
        portRow.setVisible(false);
        userRow.setVisible(false);
        passwordRow.setVisible(false);

        formContainer.add(hostRow);
        formContainer.add(portRow);
        formContainer.add(poolNumberAnonymousRow);
        formContainer.add(poolIdeAnonymousRow);
        formContainer.add(poolTimeOutAnonymousRow);
        formContainer.add(userRow);
        formContainer.add(passwordRow);

        Button testButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonTest", session));
        Button saveButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseSaveButton", session));
        saveButton.setEnabled(false);

        typeSelect.addValueChangeListener(e -> {
            boolean isRemote = typeSelect.getValue() != DatabaseType.H2_LOCAL;
            hostRow.setVisible(isRemote);
            portRow.setVisible(isRemote);
            userRow.setVisible(isRemote);
            passwordRow.setVisible(isRemote);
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

        testButton.addClickListener(event -> {
            DbConnectivityTester.Result result = switch (typeSelect.getValue()) {
                case POSTGRESQL_REMOTE ->
                        testRemoteFields(hostField, portField, userField, passwordField, DbConnectivityTester::testPostgres);
                case H2_REMOTE ->
                        testRemoteFields(hostField, portField, userField, passwordField, DbConnectivityTester::testH2Remote);
                case H2_LOCAL ->
                    // Blank = T10's own default location, already guaranteed usable — nothing to test.
                        new DbConnectivityTester.Result(true, Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseUsingDefault", session));
            };

            new SnackBar(result.message(), result.success() ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
            saveButton.setEnabled(result.success());
        });
        formContainer.add(new ButtonRow(buttonBlue, testButton, false));

        saveButton.addClickListener(event -> {
            AccountDbConfig config = AccountDbConfig.update(
                    typeSelect.getValue(),
                    hostField.getValue(),
                    Integer.parseInt(String.valueOf(portField.getValue())),
                    userField.getValue(),
                    passwordField.getValue(),
                    poolNumber.getValue(),
                    poolIde.getValue(),
                    poolTimeOut.getValue());
            DbTargetConfigStore.saveTempo(config);
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.save",
                    "type=" + typeSelect.getValue() + ", host=" + hostField.getValue() + ", port=" + portField.getValue());
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseSavedRestart", session), SnackBar.Type.SUCCESS).show();
            saveButton.setEnabled(false);
        });

        Button resetButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseResetHostDefault", session));
        resetButton.addClickListener(event -> {
            DbTargetConfigStore.clear();
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), null, "db.reset", "reverted to host default");
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseClearedRestart", session), SnackBar.Type.SUCCESS).show();
        });
        formContainer.add(new ButtonRow(buttonRed, saveButton, false));
        formContainer.add(new ButtonRow(buttonGrey, resetButton, false));

        getContent().add(formContainer);
    }

    private static DbConnectivityTester.Result testRemoteFields(TextField hostField, NumberField portField,
                                                                TextField userField, PasswordField passwordField,
                                                                RemoteTester tester) {
        String realmId = AppContext.get().getDefaultRealmId();
        VaadinSession session = VaadinSession.getCurrent();
        if (hostField.isEmpty() || userField.isEmpty()) {
            return new DbConnectivityTester.Result(false, Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBaseHostUserRequired", session));
        }
        int port;
        try {
            port = Integer.parseInt(String.valueOf(portField.getValue()));
        } catch (NumberFormatException e) {
            return new DbConnectivityTester.Result(false, Prefs.translate(realmId, I18nName.account.getValue(), "T10DataBasePortNumber", session));
        }
        // T10 always connects to its own fixed database name (CommonDir.T10user) regardless of
        // what's configured here — testing against anything else wouldn't reflect what will
        // actually be used once this config is applied.
        return tester.test(hostField.getValue(), port, CommonDir.dataBaseConfName.getValue(), userField.getValue(), passwordField.getValue());
    }

    @FunctionalInterface
    private interface RemoteTester {
        DbConnectivityTester.Result test(String host, int port, String database, String user, String password);
    }
}
