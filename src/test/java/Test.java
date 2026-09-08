import com.projectt48.T10.api.AccountModuleInitializer;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.records.AppConfig;

import static com.projectt48.T10.db.AccountDbManager.startH2Console;

public class Test {

    public static void main(String[] args) {
        new AccountModuleInitializer().appPref(new AppConfig(T12.class)
                .withAppName("testing")
                .withDarkTheme(false)
                .withDefaultRealm()
                .withAdminEmail("t48project@gmail.com")).register();

        new AccountModuleInitializer().appPref(new AppConfig(T11.class)
                .withAppName("testing")
                .withDarkTheme(true)
                .withAdminEmail("t48project@gmail.com")).register();

        Server app = new TomcatServer();
        startH2Console();
        app.run(args);
    }
}