import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T12;

public class Test {

    public static void main(String[] args) {
        // 0.0.166: appPref(AppConfig.with…()) removed — what a realm starts with is declared on its
        // class (RealmSettingsSupport: appName(), darkTheme(), instance(), adminEmail()…).
        new RealmRegister().realm(T12.class).register();

        new RealmRegister().realm(T11.class).register();

        Server app = new TomcatServer();
        app.run(args);
    }
}
