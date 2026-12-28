package com.projectt48.T10.mail;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Mail;
import com.projectt48.T10.api.PasswordRecovery;
import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.enums.RecoveryResult;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.MailSupport;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.T10.testing.FakeSmtpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What needs a JVM of its own: T10 without the mail library, and a server with a certificate to trust. */
@Tag("slow")
class MailOptionalTest {

    private static final String DONE = "MAIL-CHILD-DONE";

    /** A realm that asks for everything: a server, confirmed addresses. */
    public static class Asking implements FullRealmDefinition, MailSupport {
        @Override
        public String getRealmId() {
            return "Asking";
        }

        @Override
        public String instance() {
            return "nolib";
        }

        @Override
        public List<Locale> getAvailableLocales() {
            return List.of(Locale.FRENCH);
        }

        @Override
        public MailServerSettings mailServer() {
            return new MailServerSettings("localhost", Integer.getInteger("smtp.port", 2525), MailEncryption.STARTTLS,
                    FakeSmtpServer.USER, FakeSmtpServer.PASSWORD, "noreply@example.com", null);
        }

        @Override
        public boolean confirmedAddressRequired() {
            return true;
        }
    }

    /** T10 started as an application starts it, without the library: everything as without mail. */
    public static final class WithoutLibrary {
        public static void main(String[] args) {
            check(!MailLibrary.isPresent(), "the library is on the class path");
            new RealmRegister().realm(Asking.class).register();
            check(!Mail.isAvailable("Asking"), "mail available");
            check(Mail.send("Asking", "a@example.com", "s", "t", null).problem().name().equals("LIBRARY"), "send");
            check(MailActions.servers("Asking").size() == 1, "the server given is recorded, for the day the library comes");
            check(MailActions.preview("Asking", "Asking", MailType.CONFIRM_ADDRESS, Locale.FRENCH).text().contains("12345678"),
                    "preview");
            String idUser = Accounts.registerAccount("Asking", "a@example.com", "a", "Password-for-tests-1").orElseThrow().idUser();
            check(!Auth.login("Asking", "a@example.com", "Password-for-tests-1", "10.0.0.1", null, new FakeHttpSession())
                    .toString().contains("CONFIRM_ADDRESS"), "held for an address nothing can confirm");
            String key = RescueKeys.regenerateRescueKeysWithoutProof("Asking", idUser).getFirst();
            FakeHttpSession session = new FakeHttpSession();
            check(PasswordRecovery.start("Asking", "a@example.com", "10.0.0.1", session), "start");
            check(PasswordRecovery.complete("Asking", null, key, "Password-for-tests-2", "Password-for-tests-2", session)
                    == RecoveryResult.CHANGED, "the key alone");
            System.out.println(DONE);
            System.exit(0);
        }
    }

    /** The class's server, recorded once, over STARTTLS with a certificate this JVM trusts — or does not. */
    public static final class OverTls {
        public static void main(String[] args) {
            new RealmRegister().realm(Asking.class).register();
            String expected = args[0];
            var result = Mail.send("Asking", "tls@example.com", "s", "t", null);
            check(expected.equals(result.isAccepted() ? "ACCEPTED" : result.problem().name()), "got " + result);
            check(MailActions.isAddressRequired("Asking", "Asking"), "the rule is seeded with the server");
            // Removed on the screen, it does not come back with the next start.
            MailActions.remove("Asking", MailActions.servers("Asking").getFirst().serverId());
            MailSeed.settle();
            check(MailActions.servers("Asking").isEmpty(), "the seed came back");
            System.out.println(DONE);
            System.exit(0);
        }
    }

    private static void check(boolean good, String what) {
        if (!good) {
            System.out.println("WRONG: " + what);
            System.exit(1);
        }
    }

    @Test
    @DisplayName("Without the mail library T10 starts and works as without mail")
    void withoutLibrary(@TempDir Path folder) throws Exception {
        String classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .filter(entry -> !entry.replace('\\', '/').contains("/org/eclipse/angus/jakarta.mail/"))
                .filter(entry -> !new File(entry).getName().startsWith("angus-mail"))
                .filter(entry -> !new File(entry).getName().startsWith("jakarta.mail"))
                .collect(Collectors.joining(File.pathSeparator));
        run(folder, classPath, WithoutLibrary.class, List.of());
    }

    @Test
    @DisplayName("STARTTLS goes through with a trusted certificate, and not without")
    void certificate(@TempDir Path folder) throws Exception {
        Path store = folder.resolve("smtp.p12");
        String secret = "test-store-only";
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "smtp", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=localhost",
                "-ext", "san=dns:localhost", "-validity", "3", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", secret).redirectErrorStream(true).start();
        keytool.getInputStream().readAllBytes();
        assertEquals(0, keytool.waitFor());
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, secret.toCharArray());
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, secret.toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        String classPath = System.getProperty("java.class.path");
        try (FakeSmtpServer smtp = new FakeSmtpServer(tls)) {
            String port = "-Dsmtp.port=" + smtp.port();
            run(folder.resolve("trusting"), classPath, OverTls.class,
                    List.of(port, "-Djavax.net.ssl.trustStore=" + store, "-Djavax.net.ssl.trustStorePassword=" + secret),
                    "ACCEPTED");
            assertEquals(Set.of("tls@example.com"), smtp.received().stream().map(FakeSmtpServer.Received::to)
                    .collect(Collectors.toSet()));
            run(folder.resolve("wary"), classPath, OverTls.class, List.of(port), "ENCRYPTION");
            assertEquals(1, smtp.received().size(), "Nothing handed to a server not recognised");
        }
    }

    private static void run(Path folder, String classPath, Class<?> main, List<String> options, String... args)
            throws Exception {
        Files.createDirectories(folder);
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(options);
        command.addAll(List.of("-cp", classPath, main.getName()));
        command.addAll(List.of(args));
        ProcessBuilder child = new ProcessBuilder(command).redirectErrorStream(true);
        // Never this machine's folders.
        child.environment().put("T10_DATA_DIR", folder.resolve("data").toString());
        child.environment().put("LOGFACILITY_DATA_DIR", folder.resolve("log").toString());
        Path said = folder.resolve("said.txt");
        Process process = child.redirectOutput(said.toFile()).start();
        assertTrue(process.waitFor(90, TimeUnit.SECONDS), "Still running after 90 s");
        // What it says comes in whatever charset this machine writes.
        String output = new String(Files.readAllBytes(said), StandardCharsets.UTF_8);
        assertTrue(output.contains(DONE), output.substring(Math.max(0, output.length() - 4000)));
    }
}
