package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.projectt48.T10.functions.T10Instance.getPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the databases are at a start (docs/PLAN-STRUCTURE-BASES.md): the application's code has its
 * say once, at the first start, checked before anything is recorded; afterwards the recorded structure
 * alone, changed by a move validated from the screen — applied at the next start, undone if that
 * start does not complete.
 */
@Tag("platform")
class StructureBootTest {

    private static final char[] PASSPHRASE = "Phrase-De-Passe-2026!".toCharArray();
    private static final char[] ARCHIVE_PASSPHRASE = "Phrase-D-Archive-2026!".toCharArray();
    /** This instance, as the plan sees it; another instance. */
    private static final String HERE = "shop";
    private static final String OTHER = "zother";

    @TempDir
    Path serverDir;

    /** What the application's initialisation code gives, database by database. */
    private final Map<DbStore, DbTarget> given = new HashMap<>();
    private final List<T10Databases> opened = new ArrayList<>();
    private final List<Server> servers = new ArrayList<>();
    private final List<ImportSet> imports = new ArrayList<>();
    private StructureFiles before;

    @BeforeEach
    void firstStart() {
        before = StructureFiles.setAside();
        PendingRestore.cancel();
    }

    @AfterEach
    void putBack() {
        opened.forEach(T10Databases::close);
        imports.forEach(ImportSet::close);
        servers.forEach(Server::stop);
        PendingRestore.cancel();
        before.putBack();
    }

    private StructureBoot boot() {
        return new StructureBoot(given::get);
    }

    private void giveAll(Map<DbStore, JdbcDataSource> sources) {
        sources.forEach((store, source) -> given.put(store, DbTarget.of(source)));
    }

    /** A start, to its end: the databases opened on the structure, then settled. */
    private T10Databases start(StructureBoot boot) {
        T10Databases databases = open(boot);
        boot.settle(databases, transfers(databases));
        return databases;
    }

    private T10Databases open(StructureBoot boot) {
        T10Databases databases = T10Databases.decidedAtFirstUse(boot::targetOf);
        opened.add(databases);
        return databases;
    }

    private static Function<DbStore, DatabaseTransferService> transfers(T10Databases databases) {
        Map<DbStore, DatabaseTransferService> transfers = new HashMap<>();
        return store -> transfers.computeIfAbsent(store, s -> new DatabaseTransferService(databases.get(s)));
    }

    private Server h2Server() throws SQLException, IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        // Its own folder: two servers are two machines, not two doors on the same files.
        Server server = Server.createTcpServer("-tcpPort", String.valueOf(port), "-baseDir",
                Files.createTempDirectory(serverDir, "h2").toString(), "-ifNotExists").start();
        servers.add(server);
        return server;
    }

    private static DbConfig h2Remote(Server server, String user, String password) {
        return DbConfig.remote(DatabaseType.H2_REMOTE, "127.0.0.1", server.getPort(), user, password, 1, 5, 10_000L);
    }

    private static boolean hasUser(T10Databases databases, String idUser) throws SQLException {
        return IsolatedDatabases.has(databases, T10Databases.ACCOUNTS, "SELECT 1 FROM confUser WHERE idUser = ?", idUser);
    }

    // ===== The first start =====

    @Test
    @DisplayName("The first start records what the application gives, once its connections are checked")
    void firstStartRecordsTheSeed() {
        Map<DbStore, JdbcDataSource> sources = IsolatedDatabases.newSources();
        giveAll(sources);
        StructureBoot boot = boot();

        DbStructure structure = boot.structure();

        for (DbStore store : T10Databases.STORES) {
            assertTrue(structure.get(store).isSupplied(), store.id());
            assertSame(sources.get(store), boot.targetOf(store).dataSource());
        }
        assertEquals(structure, DbStructureStore.recorded().orElseThrow());

        T10Databases databases = start(boot);
        assertTrue(InstallationIdentity.consistent(databases), "Settled: the three carry this instance");
        DbStructure sealed = DbStructureStore.recorded().orElseThrow();
        for (DbStore store : T10Databases.STORES) {
            assertEquals(InstallationIdentity.read(databases.get(store)).orElseThrow().seal(), sealed.get(store).seal(),
                    "The structure knows which database sits in each place");
        }
    }

    @Test
    @DisplayName("Given nothing, the first start is T10's local files — said as nobody's choice")
    void firstStartWithNothingIsTheLocalFile() {
        DbStructure structure = boot().structure();

        for (DbStore store : T10Databases.STORES) {
            DbPlace place = structure.get(store);
            assertEquals(DatabaseType.H2_LOCAL, place.config().type());
            assertEquals(DbPlace.Origin.DEFAULT, place.origin());
        }
    }

    @Test
    @DisplayName("A first start that cannot connect is refused and records nothing: the next start is not held by it")
    void refusedFirstStartRecordsNothing() {
        Map<DbStore, JdbcDataSource> sources = IsolatedDatabases.newSources();
        giveAll(sources);
        JdbcDataSource absent = new JdbcDataSource();
        absent.setURL("jdbc:h2:mem:t10-absente-" + UUID.randomUUID() + ";IFEXISTS=TRUE");
        given.put(T10Databases.ACCOUNTS, DbTarget.of(absent));
        StructureBoot boot = boot();

        IllegalStateException refused = assertThrows(IllegalStateException.class, boot::structure);

        assertTrue(refused.getMessage().contains("First start refused, nothing recorded")
                && refused.getMessage().contains("'accounts'"), refused.getMessage());
        assertTrue(DbStructureStore.recorded().isEmpty());
        assertEquals(refused.getMessage(), boot.refusal().orElseThrow());
        assertThrows(IllegalStateException.class, () -> boot.targetOf(T10Databases.VAULT), "Refused at every call");

        giveAll(sources);
        assertTrue(boot().structure().get(T10Databases.ACCOUNTS).isSupplied(), "Fixed, the next start goes");
    }

    @Test
    @DisplayName("Two databases in one place are refused at the first start")
    void sharedPlaceIsRefused() {
        Map<DbStore, JdbcDataSource> sources = IsolatedDatabases.newSources();
        giveAll(sources);
        given.put(T10Databases.VAULT, DbTarget.of(sources.get(T10Databases.ACCOUNTS)));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> boot().structure());

        assertTrue(refused.getMessage().contains("'accounts' and 'vault'"), refused.getMessage());
        assertTrue(DbStructureStore.recorded().isEmpty());
    }

    @Test
    @DisplayName("The first start never puts new databases beside an instance's — but takes back its three")
    void firstStartNeverMixesNewAndExisting() {
        IsolatedDatabases existing = IsolatedDatabases.create();
        InstallationIdentity.establish(existing.databases, null, Map.of());
        giveAll(IsolatedDatabases.newSources());
        given.put(T10Databases.ACCOUNTS, DbTarget.of(existing.sources.get(T10Databases.ACCOUNTS)));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> boot().structure());
        assertTrue(refused.getMessage().contains("others are new"), refused.getMessage());

        // T10's data folder lost, its three databases kept: they are taken back as they are.
        giveAll(existing.sources);
        T10Databases databases = start(boot());
        assertEquals(InstallationIdentity.current(existing.databases), InstallationIdentity.current(databases));
    }

    @Test
    @DisplayName("The first start refuses another instance's databases, naming the two, and records nothing")
    void firstStartRefusesAnotherInstance() throws SQLException {
        IsolatedDatabases existing = IsolatedDatabases.create();
        InstallationIdentity.establish(existing.databases, null, Map.of());
        for (DbStore store : T10Databases.STORES) {
            existing.execute(store, "UPDATE confInstallation SET installationId = ?", OTHER);
        }
        giveAll(existing.sources);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> boot().structure());

        assertTrue(refused.getMessage().contains("instance " + OTHER)
                && refused.getMessage().contains("instance " + T10Instance.id()), refused.getMessage());
        assertTrue(DbStructureStore.recorded().isEmpty());
    }

    @Test
    @DisplayName("The first start takes back the three databases of an installation from before the instances")
    void firstStartTakesBackAFormerInstallation() throws SQLException {
        IsolatedDatabases existing = IsolatedDatabases.create();
        InstallationIdentity.establish(existing.databases, null, Map.of());
        String former = UUID.randomUUID().toString();
        for (DbStore store : T10Databases.STORES) {
            existing.execute(store, "UPDATE confInstallation SET installationId = ?", former);
        }
        giveAll(existing.sources);

        T10Databases databases = start(boot());

        assertEquals(T10Instance.id(), InstallationIdentity.current(databases).orElseThrow());
        assertTrue(InstallationIdentity.consistent(databases));
    }

    @Test
    @DisplayName("A pool of the application outside a schema of this instance refuses the first start, which records nothing")
    void firstStartRefusesAnUnprefixedPool() {
        giveAll(IsolatedDatabases.newSources());
        JdbcDataSource publicSchema = new JdbcDataSource();
        publicSchema.setURL("jdbc:h2:mem:t10-public-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        given.put(T10Databases.VAULT, DbTarget.of(publicSchema));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> boot().structure());

        assertTrue(refused.getMessage().contains("'vault'") && refused.getMessage().contains("schema PUBLIC")
                && refused.getMessage().contains(T10Instance.prefix()), refused.getMessage());
        assertTrue(DbStructureStore.recorded().isEmpty());
    }

    @Test
    @DisplayName("A structure recorded without the prefix is not taken over: the start is refused, naming the database")
    void unprefixedStructureRefusesTheStart() throws Exception {
        Server server = h2Server();
        DbConfig unprefixed = h2Remote(server, "comptes", "Pw-Comptes-2026").withDatabase("accounts");
        DbStructureStore.record(new DbStructure(DbPlace.internal(unprefixed, DbPlace.Origin.SCREEN),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT)));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> boot().structure());

        assertTrue(refused.getMessage().contains("'accounts'") && refused.getMessage().contains("database accounts")
                && refused.getMessage().contains(T10Instance.prefix() + "accounts"), refused.getMessage());
    }

    @Test
    @DisplayName("Structure lost, server databases renamed (a 0.0.145 schema): the next start takes them back, content intact")
    void lostStructureTakesBackRenamedServerDatabases() throws Exception {
        Path base = Files.createTempDirectory(serverDir, "h2");
        Server before = Server.createTcpServer("-tcpPort", "0", "-baseDir", base.toString(), "-ifNotExists").start();
        servers.add(before);
        for (DbStore store : T10Databases.STORES) {
            given.put(store, new DbTarget(DbManager.withInstanceNames(store,
                    h2Remote(before, "ancien_" + store.id(), "Pw-" + store.id() + "-2026").withDatabase("ancien_" + store.id())), null));
        }
        T10Databases first = start(boot());
        String idUser = "renomme-" + UUID.randomUUID();
        IsolatedDatabases.execute(first, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                idUser, idUser + "@example.com");
        first.close();
        before.stop();

        // What the owner does by hand: the names this instance expects now (ALTER SCHEMA … RENAME on
        // PostgreSQL), and the instance's folder gone with its structure.
        for (DbStore store : T10Databases.STORES) {
            Files.move(base.resolve(T10Instance.prefix() + "ancien_" + store.id() + ".mv.db"),
                    base.resolve(T10Instance.prefix() + store.id() + ".mv.db"));
        }
        StructureFiles.setAside();
        Server after = Server.createTcpServer("-tcpPort", "0", "-baseDir", base.toString(), "-ifNotExists").start();
        servers.add(after);
        for (DbStore store : T10Databases.STORES) {
            given.put(store, new DbTarget(DbManager.withInstanceNames(store, h2Remote(after, "ancien_" + store.id(), "Pw-" + store.id() + "-2026")), null));
        }

        T10Databases databases = start(boot());

        assertTrue(hasUser(databases, idUser), "The renamed databases are the ones opened, their content intact");
        assertTrue(InstallationIdentity.consistent(databases));
        DbStructure recorded = DbStructureStore.recorded().orElseThrow();
        for (DbStore store : T10Databases.STORES) {
            assertEquals(InstallationIdentity.read(databases.get(store)).orElseThrow().seal(), recorded.get(store).seal(),
                    "Recorded again with the seals they carry");
        }
    }

    // ===== Afterwards =====

    @Test
    @DisplayName("Once recorded, what the application's code describes changes nothing — it is said")
    void hostChangeIsIgnoredAndSaid() {
        DbStructure recorded = new DbStructure(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT));
        DbStructureStore.record(recorded);
        given.put(T10Databases.ACCOUNTS, new DbTarget(DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432,
                "t10", "secret", 1, 5, 10_000L)));
        given.put(T10Databases.VAULT, DbTarget.of(IsolatedDatabases.newSources().get(T10Databases.VAULT)));
        StructureBoot boot = boot();

        assertEquals(recorded, boot.structure());
        assertEquals(DatabaseType.H2_LOCAL, boot.targetOf(T10Databases.ACCOUNTS).dbConfig().type());
        assertNull(boot.targetOf(T10Databases.VAULT).dataSource(), "The application's pool is not taken either");
        List<StructureBoot.HostDifference> differences = boot.hostDifferences();
        assertEquals(2, differences.size(), differences.toString());
        assertEquals(T10Databases.ACCOUNTS, differences.get(0).store());
        assertEquals("db.test", differences.get(0).declared().config().host());
        assertEquals(T10Databases.VAULT, differences.get(1).store());
        assertTrue(differences.get(1).givesItsOwnPool());
    }

    @Test
    @DisplayName("The application's code giving again what the first start recorded is no difference")
    void sameSeedIsNoDifference() throws Exception {
        Server server = h2Server();
        given.put(T10Databases.ACCOUNTS, new DbTarget(h2Remote(server, "comptes", "Comptes-Mot-1")));
        given.put(T10Databases.VAULT, new DbTarget(h2Remote(server, "coffre", "Coffre-Mot-3")));
        given.put(T10Databases.CONFIGURATION, new DbTarget(h2Remote(server, "reglages", "Reglages-Mot-2")));
        DbStructure recorded = boot().structure();
        assertEquals(DbPlace.Origin.HOST, recorded.get(T10Databases.ACCOUNTS).origin());
        assertEquals(T10Instance.id() + "_accounts", recorded.get(T10Databases.ACCOUNTS).config().database(),
                "A name left blank is recorded prefixed by the instance");

        // Read back from its file, passwords unsealed: the same as what the code gives.
        StructureBoot next = boot();
        assertEquals(recorded, next.structure());
        assertEquals(List.of(), next.hostDifferences());
    }

    @Test
    @DisplayName("A database the application supplies since the first start, not given at this one: refused, never a local file")
    void missingSuppliedPoolRefusesTheStart() {
        DbStructureStore.record(new DbStructure(DbPlace.supplied(),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT)));
        StructureBoot boot = boot();

        IllegalStateException refused = assertThrows(IllegalStateException.class, boot::structure);

        assertTrue(refused.getMessage().contains("'accounts' is supplied") && refused.getMessage().contains("never falls back"),
                refused.getMessage());
    }

    // ===== Moves =====

    /** This instance on the application's pools, one account in it. */
    private record Running(StructureBoot boot, T10Databases databases, String idUser) {
    }

    private Running running() throws SQLException {
        giveAll(IsolatedDatabases.newSources());
        StructureBoot boot = boot();
        T10Databases databases = start(boot);
        String idUser = "deplace-" + UUID.randomUUID();
        IsolatedDatabases.execute(databases, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                idUser, idUser + "@example.com");
        return new Running(boot, databases, idUser);
    }

    /** Each database's place on the server: its own login. */
    private static DbConfig serverTarget(Server server, DbStore store) {
        if (store.equals(T10Databases.ACCOUNTS)) {
            return DbManager.withInstanceNames(store, h2Remote(server, "comptes", "Pw-Comptes-2026"));
        }
        if (store.equals(T10Databases.VAULT)) {
            return DbManager.withInstanceNames(store, h2Remote(server, "coffre", "Pw-Coffre-2026"));
        }
        return DbManager.withInstanceNames(store, h2Remote(server, "reglages", "Pw-Reglages-2026"));
    }

    /** The set the running databases export, its three files given to the « Import » view. */
    private ImportSet exportedSet(Running running) throws IOException {
        Function<DbStore, DatabaseTransferService> transfers = transfers(running.databases());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        T10Archive.write(ArchiveFormat.ZIP, transfers, ARCHIVE_PASSPHRASE.clone(), out);
        Path folder = Files.createTempDirectory(serverDir, "jeu");
        ImportSet set = ImportSet.create();
        imports.add(set);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                Path file = Files.write(folder.resolve(entry.getName()), zip.readAllBytes());
                for (DbStore store : T10Databases.STORES) {
                    if (T10Archive.fileOf(store).equals(entry.getName())) {
                        set.add(store, file, entry.getName(),
                                store.equals(T10Databases.VAULT) ? ARCHIVE_PASSPHRASE.clone() : null, transfers.apply(store));
                    }
                }
            }
        }
        assertTrue(set.complete());
        return set;
    }

    /** Another instance's three databases on the server, with an account of its own — that account. */
    private String anotherInstanceOn(Server server) throws SQLException {
        T10Databases there = T10Databases.decidedAtFirstUse(store -> new DbTarget(serverTarget(server, store)));
        opened.add(there);
        InstallationIdentity.establish(there, null, Map.of());
        for (DbStore store : T10Databases.STORES) {
            IsolatedDatabases.execute(there, store, "UPDATE confInstallation SET installationId = ?", OTHER);
        }
        String thereUser = "ailleurs-" + UUID.randomUUID();
        IsolatedDatabases.execute(there, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                thereUser, thereUser + "@example.com");
        return thereUser;
    }

    /** What the screen plans for the three targets on the server, each as {@code content}. */
    private static Map<DbStore, StructureMoves.Planned> plannedOn(Server server, Running running, DbMove.Content content,
                                                                StructureMoves.Held held) throws SQLException {
        Map<DbStore, StructureMoves.Planned> planned = new HashMap<>();
        for (DbStore store : T10Databases.STORES) {
            DbConfig target = serverTarget(server, store);
            StructureMoves.Inspection found = StructureMoves.inspect(store, target, running.boot().structure());
            assertEquals(held, found.held(), store.id());
            planned.put(store, new StructureMoves.Planned(DbPlace.internal(target, DbPlace.Origin.SCREEN), content,
                    found.instance()));
        }
        return planned;
    }

    /**
     * Validated from the screen: the three databases to a server, replaced there by the set the running
     * ones exported — the backup archive written first.
     */
    private DbMove validatedMove(Running running, Server server) throws IOException, SQLException {
        ImportSet set = exportedSet(running);
        Map<DbStore, StructureMoves.Planned> planned = plannedOn(server, running, DbMove.Content.IMPORT,
                StructureMoves.Held.EMPTY);
        DbMove move = StructureMoves.plan(T10Instance.id(), planned, set.mark(), false, System.currentTimeMillis()).move();
        ByteArrayOutputStream backup = new ByteArrayOutputStream();

        ExportHeader.SetMark mark = StructureMoves.prepare(transfers(running.databases()), move, set, ArchiveFormat.TAR_GZ,
                PASSPHRASE.clone(), backup);

        assertEquals(T10Instance.id(), mark.installationId(), "The backup archive is written first");
        assertNotEquals(set.mark().setId(), mark.setId(), "The backup is a set of its own");
        assertTrue(backup.size() > 0);
        assertEquals(Set.copyOf(T10Databases.STORES), PendingRestore.deposited());
        StructureMoves.arm(move);
        return move;
    }

    @Test
    @DisplayName("A move waits for the next start, which applies it: the set restored, the structure changed")
    void moveIsAppliedAtTheNextStart() throws Exception {
        Running running = running();
        Server server = h2Server();
        validatedMove(running, server);
        assertTrue(running.boot().structure().get(T10Databases.ACCOUNTS).isSupplied(), "Nothing changes before the restart");

        StructureBoot next = boot();
        DbStructure structure = next.structure();
        for (DbStore store : T10Databases.STORES) {
            assertEquals(DatabaseType.H2_REMOTE, structure.get(store).config().type(), store.id());
        }
        T10Databases databases = open(next);
        // Before settle the targets are opened but still empty: nothing may conclude from that —
        // an administrator created now would be nobody's once the import has run.
        assertFalse(hasUser(databases, running.idUser()), "The import has not run yet");
        assertFalse(next.isEstablished(), "Not established before settle");
        assertTrue(next.settle(databases, transfers(databases)), "A restore was applied");
        assertTrue(next.isEstablished());

        assertTrue(hasUser(databases, running.idUser()), "The accounts came with the set");
        assertTrue(InstallationIdentity.consistent(databases));
        assertEquals(T10Instance.id(), InstallationIdentity.current(databases).orElseThrow());
        assertTrue(DbStructureStore.pendingMove().isEmpty(), "Applied once");
        assertFalse(DbStructureStore.hasPrevious());
        assertTrue(PendingRestore.deposited().isEmpty());
        DbStructure recorded = DbStructureStore.recorded().orElseThrow();
        DbConfig accountsTarget = serverTarget(server, T10Databases.ACCOUNTS);
        assertEquals(accountsTarget, recorded.get(T10Databases.ACCOUNTS).config());
        assertNotNull(recorded.get(T10Databases.ACCOUNTS).seal());
        assertTrue(next.hostDifferences().stream()
                        .anyMatch(d -> d.store().equals(T10Databases.ACCOUNTS) && d.givesItsOwnPool()),
                "The application's pool, still given for the accounts, is no longer taken: " + next.hostDifferences());

        // What the screen says of the targets now.
        assertEquals(new StructureMoves.Inspection(StructureMoves.Held.SAME_DATABASE, T10Instance.id()),
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, recorded));
        DbStructure otherSeal = recorded.with(T10Databases.ACCOUNTS,
                recorded.get(T10Databases.ACCOUNTS).withSeal(UUID.randomUUID().toString()));
        assertEquals(StructureMoves.Held.OLDER_DATABASE,
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, otherSeal).held());
        IsolatedDatabases.execute(databases, T10Databases.ACCOUNTS, "UPDATE confInstallation SET installationId = ?", OTHER);
        assertEquals(new StructureMoves.Inspection(StructureMoves.Held.OTHER_INSTANCE, OTHER),
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, recorded));
    }

    @Test
    @DisplayName("A database moved without an import starts empty; those the move does not name stay where they are")
    void databaseMovedWithoutImportStartsEmpty() throws Exception {
        Running running = running();
        Server server = h2Server();
        Map<DbStore, StructureMoves.Planned> planned = Map.of(T10Databases.ACCOUNTS, new StructureMoves.Planned(
                DbPlace.internal(serverTarget(server, T10Databases.ACCOUNTS), DbPlace.Origin.SCREEN), DbMove.Content.EMPTY, null));
        DbMove move = StructureMoves.plan(T10Instance.id(), planned, null, false, 0L).move();
        StructureMoves.prepare(transfers(running.databases()), move, null, ArchiveFormat.ZIP, PASSPHRASE.clone(),
                OutputStream.nullOutputStream());
        assertTrue(PendingRestore.deposited().isEmpty(), "Nothing imported, nothing deposited");
        StructureMoves.arm(move);

        StructureBoot next = boot();
        DbStructure structure = next.structure();
        assertEquals(DatabaseType.H2_REMOTE, structure.get(T10Databases.ACCOUNTS).config().type());
        assertTrue(structure.get(T10Databases.VAULT).isSupplied(), "A database the move does not name stays");
        T10Databases databases = start(next);

        assertFalse(hasUser(databases, running.idUser()), "The content never follows a database: it is exported, then imported");
        assertTrue(InstallationIdentity.consistent(databases));
    }

    @Test
    @DisplayName("A move whose target no longer holds what it said is set aside at the start, with its reason")
    void moveRefusedAtStartIsSetAside() throws Exception {
        Running running = running();
        Server server = h2Server();
        DbMove keepOnEmpty = new DbMove(new DbMove.StoreMove(DbPlace.internal(serverTarget(server, T10Databases.ACCOUNTS),
                DbPlace.Origin.SCREEN), DbMove.Content.KEEP), null, null, T10Instance.id(), T10Instance.id(), null, false, 0L);
        StructureMoves.arm(keepOnEmpty);

        StructureBoot next = boot();

        assertTrue(next.structure().get(T10Databases.ACCOUNTS).isSupplied(), "T10 starts on the structure in force");
        assertTrue(DbStructureStore.pendingMove().isEmpty(), "Never retried");
        String reason = DbStructureStore.lastMoveRefusal().orElseThrow();
        assertTrue(reason.contains("is empty, and the move keeps"), reason);
        T10Databases databases = start(next);
        assertTrue(hasUser(databases, running.idUser()));
    }

    @Test
    @DisplayName("A move validated by another instance is set aside at the start, never applied")
    void moveOfAnotherInstanceIsSetAside() throws Exception {
        moveIsSetAsideWith(new DbMove.StoreMove(DbPlace.internal(serverTarget(h2Server(), T10Databases.ACCOUNTS),
                DbPlace.Origin.SCREEN), DbMove.Content.KEEP), OTHER, "validated by instance " + OTHER);
    }

    @Test
    @DisplayName("A move to a target named without the prefix is set aside at the start, never applied")
    void moveToAnUnprefixedTargetIsSetAside() throws Exception {
        DbConfig unprefixed = h2Remote(h2Server(), "comptes", "Pw-Comptes-2026").withDatabase("accounts");
        moveIsSetAsideWith(new DbMove.StoreMove(DbPlace.internal(unprefixed, DbPlace.Origin.SCREEN),
                DbMove.Content.EMPTY), T10Instance.id(), "does not begin with this instance's prefix");
    }

    private void moveIsSetAsideWith(DbMove.StoreMove accounts, String instance, String reasonSays) throws Exception {
        Running running = running();
        StructureMoves.arm(new DbMove(accounts, null, null, instance, instance, null, false, 0L));

        StructureBoot next = boot();

        assertTrue(next.structure().get(T10Databases.ACCOUNTS).isSupplied());
        String reason = DbStructureStore.lastMoveRefusal().orElseThrow();
        assertTrue(reason.contains(reasonSays), reason);
        assertTrue(hasUser(start(next), running.idUser()));
    }

    @Test
    @DisplayName("A move that fails at its start is undone: the structure before it is back for the next start")
    void failedMoveIsUndone() throws Exception {
        Running running = running();
        validatedMove(running, h2Server());
        StructureBoot next = boot();
        next.structure();
        // The deposit no longer reads as the accounts' export once the move has switched.
        Files.writeString(Path.of(getPath(CommonDir.dbRestorePending, null)).resolve("accounts.sql"),
                "-- T10 base : vault\n-- T10 moteurs : h2-postgres\nBEGIN;\nCOMMIT;\n", StandardCharsets.UTF_8);
        T10Databases databases = open(next);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> next.settle(databases, transfers(databases)));

        assertTrue(refused.getMessage().contains("The move is undone"), refused.getMessage());
        assertTrue(next.refusal().isPresent(), "This start serves nothing");
        assertFalse(next.isEstablished(), "Nor creates anything from what it read");
        assertTrue(DbStructureStore.recorded().orElseThrow().get(T10Databases.ACCOUNTS).isSupplied());
        assertFalse(DbStructureStore.hasPrevious());
        assertTrue(DbStructureStore.lastMoveRefusal().isPresent());
        assertTrue(PendingRestore.lastRefusal().isPresent());
        T10Databases after = start(boot());
        assertTrue(hasUser(after, running.idUser()), "The next start is the one before the move");
        assertTrue(LeftDatabases.listed().isEmpty(), "A move undone leaves nothing behind");
    }

    // ===== What a move leaves behind (decisions 48 to 51) =====

    /** This instance on databases T10 reaches itself, on {@code server}, one account in it. */
    private Running runningOn(Server server) throws SQLException {
        for (DbStore store : T10Databases.STORES) {
            given.put(store, new DbTarget(serverTarget(server, store)));
        }
        StructureBoot boot = boot();
        T10Databases databases = start(boot);
        String idUser = "laisse-" + UUID.randomUUID();
        IsolatedDatabases.execute(databases, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                idUser, idUser + "@example.com");
        return new Running(boot, databases, idUser);
    }

    @Test
    @DisplayName("What a move leaves is listed at the start that succeeds, checked, and deleted all together")
    void leftDatabasesAreDeletedTogether() throws Exception {
        Server first = h2Server();
        Running running = runningOn(first);
        validatedMove(running, h2Server());
        StructureBoot next = boot();
        T10Databases databases = start(next);
        running.databases().close();

        assertEquals(3, LeftDatabases.listed().size(), "The three it moved away from");
        assertTrue(LeftDatabases.check(next.structure()).stream()
                .allMatch(checked -> checked.state() == LeftDatabases.State.READY), LeftDatabases.check(next.structure()).toString());

        LeftDatabases.Outcome outcome = LeftDatabases.deleteAll(next.structure());

        assertFalse(outcome.refused());
        assertEquals(3, outcome.deleted().size());
        assertTrue(outcome.failed().isEmpty());
        assertTrue(LeftDatabases.listed().isEmpty());
        for (DbStore store : T10Databases.STORES) {
            assertTrue(InstallationIdentity.peek(store, serverTarget(first, store), false).isEmpty(),
                    store.id() + " is gone from the first server");
        }
        assertTrue(hasUser(databases, running.idUser()), "The databases in use are untouched");
        assertTrue(InstallationIdentity.consistent(databases));
    }

    @Test
    @DisplayName("One left database that is no longer the one left holds the whole deletion back")
    void oneChangedDatabaseHoldsTheDeletionBack() throws Exception {
        Server first = h2Server();
        Running running = runningOn(first);
        validatedMove(running, h2Server());
        StructureBoot next = boot();
        start(next);
        // Another database of this instance where the vault was left.
        IsolatedDatabases.execute(running.databases(), T10Databases.VAULT, "UPDATE confInstallation SET placeSeal = ?",
                UUID.randomUUID().toString());
        running.databases().close();

        LeftDatabases.Outcome outcome = LeftDatabases.deleteAll(next.structure());

        assertTrue(outcome.refused());
        assertEquals(List.of(T10Databases.VAULT.id()),
                outcome.blocking().stream().map(checked -> checked.left().storeName()).toList());
        assertEquals(LeftDatabases.State.CHANGED, outcome.blocking().getFirst().state());
        assertTrue(outcome.deleted().isEmpty(), "Nothing deleted, not even the two that could go");
        assertTrue(InstallationIdentity.peek(T10Databases.ACCOUNTS, serverTarget(first, T10Databases.ACCOUNTS), false)
                .isPresent());
        assertEquals(3, LeftDatabases.listed().size());

        LeftDatabases.forget(outcome.blocking().getFirst().left().id());
        assertEquals(2, LeftDatabases.deleteAll(next.structure()).deleted().size(), "Forgotten, it no longer holds anything back");
    }

    @Test
    @DisplayName("A move that keeps the same database under another address leaves nothing to delete")
    void sameDatabaseElsewhereIsNeverLeft() throws Exception {
        Server server = h2Server();
        Running running = runningOn(server);
        DbConfig sameByName = DbManager.withInstanceNames(T10Databases.ACCOUNTS, DbConfig.remote(DatabaseType.H2_REMOTE,
                "localhost", server.getPort(), "comptes", "Pw-Comptes-2026", 1, 5, 10_000L));
        StructureMoves.Inspection found = StructureMoves.inspect(T10Databases.ACCOUNTS, sameByName,
                running.boot().structure());
        assertEquals(StructureMoves.Held.SAME_DATABASE, found.held());
        DbMove move = StructureMoves.plan(T10Instance.id(), Map.of(T10Databases.ACCOUNTS, new StructureMoves.Planned(
                        DbPlace.internal(sameByName, DbPlace.Origin.SCREEN), DbMove.Content.KEEP, found.instance())),
                null, false, 0L).move();
        StructureMoves.prepare(transfers(running.databases()), move, null, ArchiveFormat.ZIP, PASSPHRASE.clone(),
                OutputStream.nullOutputStream());
        StructureMoves.arm(move);
        running.databases().close();

        StructureBoot next = boot();
        T10Databases databases = start(next);

        assertEquals("localhost", next.structure().get(T10Databases.ACCOUNTS).config().host());
        assertTrue(hasUser(databases, running.idUser()));
        assertTrue(LeftDatabases.listed().isEmpty(), "Same seal: the database in use, never one to delete");
    }

    @Test
    @DisplayName("The application's pools a move leaves are T10's to list, not to delete")
    void suppliedPoolsAreLeftToTheApplication() throws Exception {
        Running running = running();
        validatedMove(running, h2Server());
        StructureBoot next = boot();
        start(next);

        assertTrue(LeftDatabases.check(next.structure()).stream()
                .allMatch(checked -> checked.state() == LeftDatabases.State.MANUAL));
        LeftDatabases.Outcome outcome = LeftDatabases.deleteAll(next.structure());

        assertFalse(outcome.refused());
        assertTrue(outcome.deleted().isEmpty());
        assertEquals(3, outcome.forgotten().size(), "Taken off the list: removing them is the application's");
        assertTrue(hasUser(running.databases(), running.idUser()), "The pools are untouched");
    }

    @Test
    @DisplayName("A start that applied a move and never completed: the next one undoes the move")
    void interruptedStartIsUndone() throws Exception {
        Running running = running();
        validatedMove(running, h2Server());
        StructureBoot interrupted = boot();
        assertFalse(interrupted.structure().get(T10Databases.ACCOUNTS).isSupplied());
        assertTrue(DbStructureStore.hasPrevious());

        StructureBoot next = boot();

        assertTrue(next.structure().get(T10Databases.ACCOUNTS).isSupplied());
        assertFalse(DbStructureStore.hasPrevious());
        assertTrue(DbStructureStore.lastMoveRefusal().orElseThrow().contains("did not complete"));
        assertTrue(PendingRestore.deposited().isEmpty(), "Its deposit set aside with it");
        assertTrue(hasUser(start(next), running.idUser()));
    }

    // ===== The move the screen's choices make (decisions 33, 36 and 42) =====

    private static StructureMoves.Planned planned(DbMove.Content content, String held) {
        return new StructureMoves.Planned(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.SCREEN), content, held);
    }

    private static Map<DbStore, StructureMoves.Planned> all(StructureMoves.Planned accounts,
                                                             StructureMoves.Planned vault,
                                                             StructureMoves.Planned configuration) {
        return Map.of(T10Databases.ACCOUNTS, accounts, T10Databases.VAULT, vault, T10Databases.CONFIGURATION, configuration);
    }

    @Test
    @DisplayName("Without an import, the databases kept are of one instance: this one's, or another's taken the three together")
    void keptDatabasesAreOfOneInstance() {
        StructureMoves.Plan plan = StructureMoves.plan(HERE,
                Map.of(T10Databases.ACCOUNTS, planned(DbMove.Content.KEEP, HERE)), null, false, 0L);
        assertEquals(HERE, plan.move().installationId());
        assertEquals(HERE, plan.move().validatedOn());
        assertFalse(plan.move().takesOther());
        assertNull(plan.move().importSet());

        assertEquals(StructureMoves.PlanProblem.NOTHING_MOVED, StructureMoves.plan(HERE, Map.of(), null, false, 0L).problem());
        assertEquals(StructureMoves.PlanProblem.INSTANCES_MIXED, StructureMoves.plan(HERE,
                Map.of(T10Databases.VAULT, planned(DbMove.Content.KEEP, OTHER)), null, true, 0L).problem(),
                "Another instance's database beside this one's");
        assertEquals(StructureMoves.PlanProblem.INSTANCES_MIXED, StructureMoves.plan(HERE, all(planned(DbMove.Content.KEEP, OTHER),
                planned(DbMove.Content.EMPTY, null), planned(DbMove.Content.EMPTY, null)), null, true, 0L).problem(),
                "Another instance's database beside new ones");

        Map<DbStore, StructureMoves.Planned> three = all(planned(DbMove.Content.KEEP, OTHER),
                planned(DbMove.Content.KEEP, OTHER), planned(DbMove.Content.KEEP, OTHER));
        assertTrue(StructureMoves.takesOther(HERE, three), "The Summary offers its switch");
        assertEquals(StructureMoves.PlanProblem.OTHER_INSTANCE_NOT_CHOSEN,
                StructureMoves.plan(HERE, three, null, false, 0L).problem());
        DbMove taken = StructureMoves.plan(HERE, three, null, true, 0L).move();
        assertEquals(OTHER, taken.installationId());
        assertEquals(HERE, taken.validatedOn());
        assertTrue(taken.takesOther());

        Map<DbStore, StructureMoves.Planned> empty = all(planned(DbMove.Content.EMPTY, null),
                planned(DbMove.Content.EMPTY, null), planned(DbMove.Content.EMPTY, null));
        assertFalse(StructureMoves.takesOther(HERE, empty));
        assertEquals(HERE, StructureMoves.plan(HERE, empty, null, false, 0L).move().installationId(),
                "Three empty databases: new ones of this instance at the start");
    }

    @Test
    @DisplayName("An import takes the set into the three databases, and makes them this instance's")
    void importTakesTheThreeDatabases() {
        ExportHeader.SetMark set = new ExportHeader.SetMark("set-" + UUID.randomUUID(), OTHER, Instant.now());
        Map<DbStore, StructureMoves.Planned> threeEmpty = all(planned(DbMove.Content.IMPORT, null),
                planned(DbMove.Content.IMPORT, null), planned(DbMove.Content.IMPORT, null));

        DbMove imported = StructureMoves.plan(HERE, threeEmpty, set, false, 0L).move();
        assertEquals(HERE, imported.installationId(), "The set says only where it comes from");
        assertEquals(set.setId(), imported.importSet());
        assertFalse(imported.takesOther());

        assertEquals(StructureMoves.PlanProblem.IMPORT_INCOMPLETE, StructureMoves.plan(HERE,
                Map.of(T10Databases.ACCOUNTS, planned(DbMove.Content.IMPORT, null)), set, false, 0L).problem(),
                "One database imported");
        assertEquals(StructureMoves.PlanProblem.IMPORT_INCOMPLETE,
                StructureMoves.plan(HERE, threeEmpty, null, false, 0L).problem(), "Imported without a set");
        assertEquals(StructureMoves.PlanProblem.IMPORT_INCOMPLETE, StructureMoves.plan(HERE,
                Map.of(T10Databases.ACCOUNTS, planned(DbMove.Content.EMPTY, null)), set, false, 0L).problem(),
                "A set no database takes");

        Map<DbStore, StructureMoves.Planned> overOther = all(planned(DbMove.Content.IMPORT, OTHER),
                planned(DbMove.Content.IMPORT, HERE), planned(DbMove.Content.IMPORT, null));
        assertTrue(StructureMoves.takesOther(HERE, overOther));
        assertEquals(StructureMoves.PlanProblem.OTHER_INSTANCE_NOT_CHOSEN,
                StructureMoves.plan(HERE, overOther, set, false, 0L).problem());
        DbMove overwritten = StructureMoves.plan(HERE, overOther, set, true, 0L).move();
        assertEquals(HERE, overwritten.installationId());
        assertTrue(overwritten.takesOther());
    }

    @Test
    @DisplayName("The three databases of another instance, kept where they are: this instance's at the next start")
    void anotherInstancesDatabasesAreTakenOver() throws Exception {
        Running running = running();
        Server server = h2Server();
        String thereUser = anotherInstanceOn(server);
        Map<DbStore, StructureMoves.Planned> planned = plannedOn(server, running, DbMove.Content.KEEP,
                StructureMoves.Held.OTHER_INSTANCE);
        assertEquals(StructureMoves.PlanProblem.INSTANCES_MIXED, StructureMoves.plan(T10Instance.id(),
                Map.of(T10Databases.ACCOUNTS, planned.get(T10Databases.ACCOUNTS)), null, true, 0L).problem(),
                "One of them alone is refused");
        assertEquals(StructureMoves.PlanProblem.OTHER_INSTANCE_NOT_CHOSEN,
                StructureMoves.plan(T10Instance.id(), planned, null, false, 0L).problem());
        DbMove move = StructureMoves.plan(T10Instance.id(), planned, null, true, 0L).move();
        StructureMoves.prepare(transfers(running.databases()), move, null, ArchiveFormat.ZIP, PASSPHRASE.clone(),
                OutputStream.nullOutputStream());
        StructureMoves.arm(move);

        StructureBoot next = boot();
        assertFalse(next.structure().get(T10Databases.VAULT).isSupplied(), "Applied: "
                + DbStructureStore.lastMoveRefusal().orElse(""));
        T10Databases databases = start(next);

        assertEquals(T10Instance.id(), InstallationIdentity.current(databases).orElseThrow());
        assertTrue(InstallationIdentity.consistent(databases));
        assertTrue(hasUser(databases, thereUser));
        assertFalse(hasUser(databases, running.idUser()), "This instance's former databases are no longer used");
    }

    @Test
    @DisplayName("A set imported over another instance's databases, once chosen, replaces them and makes them this instance's")
    void importOverAnotherInstance() throws Exception {
        Running running = running();
        Server server = h2Server();
        String thereUser = anotherInstanceOn(server);
        ImportSet set = exportedSet(running);
        Map<DbStore, StructureMoves.Planned> planned = plannedOn(server, running, DbMove.Content.IMPORT,
                StructureMoves.Held.OTHER_INSTANCE);
        DbMove move = StructureMoves.plan(T10Instance.id(), planned, set.mark(), true, 0L).move();
        StructureMoves.prepare(transfers(running.databases()), move, set, ArchiveFormat.ZIP, PASSPHRASE.clone(),
                OutputStream.nullOutputStream());
        StructureMoves.arm(move);

        T10Databases databases = start(boot());

        assertEquals(T10Instance.id(), InstallationIdentity.current(databases).orElseThrow());
        assertTrue(InstallationIdentity.consistent(databases));
        assertTrue(hasUser(databases, running.idUser()), "The set's content");
        assertFalse(hasUser(databases, thereUser), "Replaced, not completed");
    }

    // ===== A database out of reach =====

    private static DataSource switchable(DataSource real, AtomicBoolean down) {
        return (DataSource) Proxy.newProxyInstance(StructureBootTest.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (self, method, args) -> {
                    if (method.getName().equals("getConnection") && down.get()) {
                        throw new SQLException("Connection refused (trial: vault cut)", "08001");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** The second start of an installation whose vault answers again a moment later. */
    private StructureBoot startedWithoutTheVault(Map<DbStore, JdbcDataSource> sources, AtomicBoolean down) {
        giveAll(sources);
        given.put(T10Databases.VAULT, DbTarget.of(switchable(sources.get(T10Databases.VAULT), down)));
        start(boot());
        down.set(true);
        return boot();
    }

    @Test
    @DisplayName("A database out of reach at the start is checked once it is back, without a restart")
    void checkedOnceBack() throws InterruptedException {
        AtomicBoolean down = new AtomicBoolean();
        StructureBoot boot = startedWithoutTheVault(IsolatedDatabases.newSources(), down);
        T10Databases databases = start(boot);

        assertFalse(boot.isEstablished());
        assertFalse(boot.establishAgain(databases), "Still down");
        down.set(false);
        // As T10 does: a database just found down is not tried again at once (DbManager).
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!boot.establishAgain(databases) && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }
        assertTrue(boot.isEstablished());
    }

    @Test
    @DisplayName("Back, but not of this installation: refused from then on, as the start would have been")
    void refusedOnceBack() throws SQLException {
        AtomicBoolean down = new AtomicBoolean();
        Map<DbStore, JdbcDataSource> sources = IsolatedDatabases.newSources();
        StructureBoot boot = startedWithoutTheVault(sources, down);
        T10Databases databases = start(boot);
        try (Connection vault = sources.get(T10Databases.VAULT).getConnection();
             Statement statement = vault.createStatement()) {
            statement.executeUpdate("UPDATE confInstallation SET installationId = 'another-instance'");
        }
        down.set(false);

        assertThrows(IllegalStateException.class, () -> {
            for (int attempt = 0; attempt < 150 && !boot.establishAgain(databases); attempt++) {
                Thread.sleep(200);
            }
        });
        assertThrows(IllegalStateException.class, () -> boot.establishAgain(databases), "For good");
        assertFalse(boot.isEstablished());
    }
}
