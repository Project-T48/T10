package com.projectt48.T10.db;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.KeyServerProblem;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.exceptions.KeyServerException;
import com.projectt48.T10.exceptions.SecretUnavailableException;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.T10.internal.UserCredentials;
import com.projectt48.T10.internal.VaultProtectionState;
import com.projectt48.T10.testing.FakeKeyServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The vault sealed through a key server (VaultProtection, docs/PLAN-PRISM.md): an outage is never a
 * loss, the server's rotations are followed, and there is always a way back.
 */
@Tag("database")
@Tag("slow")
class VaultProtectionTest extends DatabaseTestBase {

    private IsolatedDatabases isolated;
    private T10Databases t10;
    private FakeKeyServer server;

    @BeforeEach
    void start() throws Exception {
        forgetSettings();
        isolated = IsolatedDatabases.create();
        t10 = isolated.databases;
        server = new FakeKeyServer();
    }

    @AfterEach
    void stop() {
        server.close();
        forgetSettings();
    }

    private static void forgetSettings() {
        T10Instance.files().secrets().delete(CommonDir.configurationT10, KeyServerStore.NAME);
    }

    private static VaultProtection of(T10Databases databases) {
        return databases.vault().vaultProtection();
    }

    private static String encrypt(T10Databases databases, String value) {
        return GlobalEncryptCipher.encrypt(databases.vault(), value, GlobalEncryptCipher.DEFAULT_LEVEL,
                GlobalEncryptCipher.DEFAULT_ALGO);
    }

    private static GlobalEncryptCipher.Read read(T10Databases databases, String stored) {
        return GlobalEncryptCipher.read(databases.vault(), stored);
    }

    private List<String> storedKeys() {
        return queryList(t10.vault(), "SELECT keySymmetric FROM confEncryptKeyVault", rs -> rs.getString(1));
    }

    /** Turns the protection on, and gives the recovery code. */
    private String protect() {
        of(t10).changeServer(server.settings());
        VaultProtection.Prepared prepared = of(t10).prepare();
        of(t10).confirm(prepared.id());
        return prepared.recoveryCode();
    }

    /** T10 started again on the same databases: nothing in memory. */
    private void restart() {
        t10 = IsolatedDatabases.open(isolated.sources);
    }

    private void pass() {
        of(t10).pass(System.currentTimeMillis());
    }

    @Test
    @DisplayName("Without a key server nothing changes; with one, what is there and what comes is sealed")
    void sealsWhatIsThereAndWhatComes() {
        String before = encrypt(t10, "avant");
        String clearKey = storedKeys().getFirst();
        assertFalse(clearKey.contains(":"), "In clear without a key server");
        pass();
        assertFalse(of(t10).state().active());

        protect();
        String after = encrypt(t10, "après");

        assertEquals(2, storedKeys().size());
        assertTrue(storedKeys().stream().allMatch(key -> key.startsWith("t10k1:")), storedKeys().toString());
        assertTrue(storedKeys().stream().noneMatch(key -> key.contains(clearKey)));
        assertEquals("avant", read(t10, before).value());
        assertEquals("après", read(t10, after).value());
        VaultProtectionState state = of(t10).state();
        assertTrue(state.active() && state.open());
        assertEquals(2, state.sealed());
        assertEquals(0, state.waiting());
        assertNull(state.problem());
    }

    @Test
    @DisplayName("Nothing is protected before the recovery code is noted, and only the last code counts")
    void nothingBeforeTheCodeIsNoted() {
        String stored = encrypt(t10, "valeur");
        of(t10).changeServer(server.settings());
        VaultProtection.Prepared first = of(t10).prepare();
        VaultProtection.Prepared second = of(t10).prepare();
        assertFalse(first.toString().contains(first.recoveryCode()), "Never in a log");

        assertThrows(IllegalStateException.class, () -> of(t10).confirm(first.id()));
        assertFalse(of(t10).state().active());
        assertThrows(IllegalStateException.class, () -> of(t10).confirm(second.id()), "Refused once, start again");
        assertFalse(storedKeys().getFirst().startsWith("t10k1:"));
        assertEquals("valeur", read(t10, stored).value());
    }

    @Test
    @DisplayName("Server down once started: T10 goes on with the key in memory")
    void serverDownWhileRunning() {
        String stored = encrypt(t10, "valeur");
        protect();
        server.stop();
        pass();

        assertEquals(KeyServerProblem.UNREACHABLE, of(t10).state().problem());
        assertEquals("valeur", read(t10, stored).value());
        assertEquals("nouveau", read(t10, encrypt(t10, "nouveau")).value());
        assertTrue(storedKeys().stream().allMatch(key -> key.startsWith("t10k1:")));
    }

    @Test
    @DisplayName("Server down at the start: unavailable, never lost, nothing written; it reads once the server is back")
    void serverDownAtTheStart() throws Exception {
        String stored = encrypt(t10, "valeur");
        protect();
        List<String> before = storedKeys();
        server.stop();
        restart();
        pass();

        assertEquals(SecretState.UNAVAILABLE, read(t10, stored).state());
        assertThrows(SecretUnavailableException.class, () -> GlobalEncryptCipher.decrypt(t10.vault(), stored));
        assertThrows(SecretUnavailableException.class, () -> encrypt(t10, "autre"), "Never written in clear meanwhile");
        assertThrows(SecretUnavailableException.class, () -> of(t10).turnOff());
        assertThrows(SecretUnavailableException.class, () -> of(t10).prepare());
        assertEquals(before, storedKeys());
        assertFalse(of(t10).state().open());

        server.start();
        of(t10).tick(System.currentTimeMillis());
        assertEquals(SecretState.UNAVAILABLE, read(t10, stored).state(), "Not asked again before its time");
        of(t10).tick(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1));
        assertEquals("valeur", read(t10, stored).value());
    }

    @Test
    @DisplayName("A second factor out of reach is still asked for, and no code is judged — nor counted wrong")
    void secondFactorOutOfReach() {
        UserDataBase users = new UserDataBase(t10.accounts(), t10.vault());
        users.createGlobalUser("panne", "panne@example.com");
        users.linkUserToRealm("T11", new UserCredentials("panne", "panne", "MotDePasse2024!", "secret-totp"),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        protect();
        server.stop();
        restart();
        pass();

        UserDataBase after = new UserDataBase(t10.accounts(), t10.vault());
        assertTrue(after.findByIdUserRealmAndPassword("T11", "panne", "MotDePasse2024!").isPresent(),
                "The password does not depend on the key server");
        assertTrue(after.isUseOtp("T11", "panne"));
        assertThrows(SecretUnavailableException.class, () -> after.findTwoFactorByIdUser("T11", "panne"));
        assertTrue(LostSecrets.scan(t10).isEmpty(), "Nothing to repair: an outage is not a loss");
        // The way out for an administrator: a rescue key takes the second factor away, unread.
        after.updateTwoFactorSecret("T11", "panne", null, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        assertFalse(after.isUseOtp("T11", "panne"));
    }

    @Test
    @DisplayName("A captcha secret out of reach: ALTCHA stands in, nothing said lost, and saving does not erase it")
    void captchaSecretOutOfReach() throws Exception {
        CaptchaConfigDataBase captcha = new CaptchaConfigDataBase(t10.configuration(), t10.vault());
        captcha.add(new CaptchaConfig("T11", CaptchaProvider.TURNSTILE, "site", "secret-captcha"),
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        protect();
        server.stop();
        restart();
        pass();

        CaptchaConfigDataBase after = new CaptchaConfigDataBase(t10.configuration(), t10.vault());
        CaptchaConfig read = after.get("T11").orElseThrow();
        assertTrue(read.needsStandIn() && read.secretUnavailable());
        assertFalse(read.secretLost());
        assertThrows(SecretUnavailableException.class, () -> after.update(read, GlobalEncryptCipher.DEFAULT_LEVEL,
                GlobalEncryptCipher.DEFAULT_ALGO));

        server.start();
        pass();
        assertEquals("secret-captcha", after.get("T11").orElseThrow().secretKey());
        assertFalse(after.get("T11").orElseThrow().needsStandIn());
    }

    @Test
    @DisplayName("The server's key replaced without grace: sealed again from memory, and the next start opens")
    void followsARotationWithoutGrace() {
        String stored = encrypt(t10, "valeur");
        protect();
        server.replaceKey();
        pass();
        assertNull(of(t10).state().problem());

        restart();
        pass();
        assertEquals("valeur", read(t10, stored).value());
    }

    @Test
    @DisplayName("Restarted before it was sealed again: refused, and the recovery code opens; the server then follows")
    void recoveryCodeAfterALostRotation() {
        String stored = encrypt(t10, "valeur");
        String code = protect();
        server.replaceKey();
        restart();
        pass();
        assertEquals(KeyServerProblem.UNKNOWN_KEY, of(t10).state().problem());
        assertEquals(SecretState.UNAVAILABLE, read(t10, stored).state());

        assertFalse(of(t10).recover("AAAAA-BBBBB"), "A wrong code opens nothing");
        assertEquals(SecretState.UNAVAILABLE, read(t10, stored).state());
        assertTrue(of(t10).recover(" " + code.toLowerCase().replace('-', ' ')), "However it is typed");
        assertEquals("valeur", read(t10, stored).value());

        pass();
        restart();
        pass();
        assertEquals("valeur", read(t10, stored).value(), "The server seals again what the code opened");
    }

    @Test
    @DisplayName("Application revoked, store silent: each said for what it is")
    void problemsAreTold() {
        protect();
        server.silenceStore(true);
        pass();
        assertEquals(KeyServerProblem.SERVER_ERROR, of(t10).state().problem());
        server.silenceStore(false);
        server.revoke(true);
        pass();
        KeyServerProblem revoked = of(t10).state().problem();
        assertTrue(revoked == KeyServerProblem.REFUSED || revoked == KeyServerProblem.UNREACHABLE, String.valueOf(revoked));
        assertTrue(of(t10).state().open(), "Until the next start");
        server.revoke(false);
        pass();
        assertNull(of(t10).state().problem());
    }

    @Test
    @DisplayName("Renewing the key: every entry sealed anew, the former key let go, the former code useless")
    void renewsTheKey() {
        String stored = encrypt(t10, "valeur");
        String formerCode = protect();
        List<String> former = storedKeys();

        VaultProtection.Prepared renewed = of(t10).prepare();
        of(t10).confirm(renewed.id());
        assertTrue(storedKeys().stream().allMatch(key -> key.startsWith("t10k1:" + renewed.id() + ":")));
        assertNotEquals(former, storedKeys());
        assertEquals("valeur", read(t10, stored).value());

        of(t10).pass(System.currentTimeMillis() + VaultProtection.RETIRED_KEPT_MILLIS + 1);
        assertEquals(1, new VaultKeyDataBase(t10.vault()).keys().size(), "The former key is deleted");
        restart();
        server.stop();
        assertFalse(of(t10).recover(formerCode));
        assertTrue(of(t10).recover(renewed.recoveryCode()));
        assertEquals("valeur", read(t10, stored).value());
    }

    @Test
    @DisplayName("Turned off: back in clear as before, then the server can be removed — and the code does not bring it back")
    void turnsOff() {
        String stored = encrypt(t10, "valeur");
        String clear = storedKeys().getFirst();
        protect();
        of(t10).turnOff();
        assertEquals(List.of(clear), storedKeys());
        assertEquals("valeur", read(t10, stored).value());
        assertFalse(of(t10).state().active());
        assertThrows(IllegalStateException.class, () -> of(t10).removeServer(), "A late writer may still use the key");

        of(t10).pass(System.currentTimeMillis() + VaultProtection.RETIRED_KEPT_MILLIS + 1);
        of(t10).removeServer();
        assertTrue(KeyServerStore.read().isEmpty());
        assertFalse(KeyServerStore.seed(server.settings()), "The code had its say once");
        server.stop();
        restart();
        pass();
        assertEquals("valeur", read(t10, stored).value());
    }

    @Test
    @DisplayName("An entry stored in clear by a T10 that did not know yet is sealed at the next pass")
    void lateEntryIsSealed() {
        protect();
        executeUpdate(t10.vault(), "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, ?)",
                "test", "tardif", "Y2xlZg==", 1L);
        assertEquals(1, of(t10).state().waiting());
        pass();
        assertEquals(0, of(t10).state().waiting());
        assertEquals("Y2xlZg==", new EncryptKeyVaultDataBase(t10.vault()).getKey("tardif").orElseThrow());
    }

    @Test
    @DisplayName("A sealed entry moved to another transaction does not open")
    void entryIsTiedToItsTransaction() {
        protect();
        EncryptKeyVaultDataBase vault = new EncryptKeyVaultDataBase(t10.vault());
        vault.storeKey("un", "Y2xlZg==");
        executeUpdate(t10.vault(), "UPDATE confEncryptKeyVault SET idTransaction = 'deux' WHERE idTransaction = 'un'", "test");
        assertTrue(vault.getKey("deux").isEmpty());
    }

    @Test
    @DisplayName("A server that does not serve is not recorded; one that does not open the vault's key neither")
    void refusesAServerThatDoesNotServe() throws Exception {
        KeyServerSettings good = server.settings();
        KeyServerException wrong = assertThrows(KeyServerException.class,
                () -> of(t10).changeServer(good.withSecret("x".repeat(40))));
        assertFalse(wrong.getMessage().contains("xxxx"));
        assertTrue(KeyServerStore.read().isEmpty());

        protect();
        restart();
        try (FakeKeyServer other = new FakeKeyServer()) {
            other.replaceKey();
            KeyServerException refused = assertThrows(KeyServerException.class, () -> of(t10).changeServer(other.settings()));
            assertEquals(KeyServerProblem.UNKNOWN_KEY, refused.problem());
            assertEquals(good.endpoint(), KeyServerStore.read().orElseThrow().endpoint());

            pass();
            of(t10).changeServer(other.settings());
            assertEquals(other.settings().endpoint(), KeyServerStore.read().orElseThrow().endpoint(),
                    "Its key open, T10 moves to another server");
        }
    }

    @Test
    @DisplayName("What fails in the application itself is not put on the server")
    void aLocalFailureIsNotTheServers() {
        try (KeyServer client = KeyServer.at(server.settings())) {
            KeyServerException local = assertThrows(KeyServerException.class, () -> client.open(new byte[]{1, 2, 3}));
            assertEquals(KeyServerProblem.LOCAL, local.problem());
            assertFalse(local.problem().isPassing());
        }
    }

    @Test
    @DisplayName("The reasons of a more recent vector are told too")
    void reasonsOfAMoreRecentVector() {
        for (String reason : List.of("NO_KEY", "KEY_LOST", "KEY_REPLACED")) {
            assertEquals(KeyServerProblem.UNKNOWN_KEY, KeyServer.problemOf(reason));
        }
        assertEquals(KeyServerProblem.UNSUPPORTED, KeyServer.problemOf("SOMETHING_LATER"));
    }

    @Test
    @DisplayName("The settings are kept with their secret sealed, and in no text")
    void secretIsNotKeptInClear() throws Exception {
        KeyServerSettings settings = server.settings();
        of(t10).changeServer(settings);
        assertEquals(settings, KeyServerStore.read().orElseThrow());
        assertFalse(settings.toString().contains(settings.secret()));
        try (var files = Files.list(T10Instance.files().folder(CommonDir.configurationT10))) {
            for (var file : files.filter(one -> one.getFileName().toString().startsWith(KeyServerStore.NAME)
                    && Files.isRegularFile(one)).toList()) {
                assertFalse(Files.readString(file).contains(settings.secret()), file.toString());
            }
        }
    }

    @Test
    @DisplayName("Prism's export is read by its fields, whatever class it names")
    void readsPrismsExport() {
        KeyServerSettings settings = server.settings();
        String export = """
                {"exportImport": {"type": "com.projectt48.globalEncryptPrism.model.provisionedApplication",
                 "dataModel": {"idClient": "%s", "zoneId": "%s", "secretId": "%s", "zonePublicKey": "%s", "zoneReused": false},
                 "minify": false}}""".formatted(settings.application(), settings.zone(), settings.secret(), settings.zonePublicKey());
        assertEquals(settings, KeyServerSettings.fromExport(settings.endpoint(), export));
        assertThrows(IllegalArgumentException.class, () -> KeyServerSettings.fromExport(settings.endpoint(), "<xml/>"));
        assertThrows(IllegalArgumentException.class, () -> KeyServerSettings.fromExport("https://prism:9021", export));
        assertThrows(IllegalArgumentException.class, () -> KeyServerSettings.fromExport("tcp://prism", export));
    }
}
