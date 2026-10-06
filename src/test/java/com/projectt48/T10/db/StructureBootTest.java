package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;
import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.projectt48.T10.functions.I18n.getPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @TempDir
    Path serverDir;

    /** What the application's initialisation code gives, database by database. */
    private final Map<DbStore, DbTarget> given = new HashMap<>();
    private final List<T10Databases> opened = new ArrayList<>();
    private final List<Server> servers = new ArrayList<>();
    private StructureFiles before;

    @BeforeEach
    void firstStart() {
        before = StructureFiles.setAside();
        PendingRestore.cancel();
    }

    @AfterEach
    void putBack() {
        opened.forEach(T10Databases::close);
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
        Server server = Server.createTcpServer("-tcpPort", String.valueOf(port), "-baseDir", serverDir.toString(),
                "-ifNotExists").start();
        servers.add(server);
        return server;
    }

    private static DbConfig h2Remote(Server server, String user, String password) {
        return DbConfig.update(DatabaseType.H2_REMOTE, "127.0.0.1", server.getPort(), user, password, 1, 5, 10_000L);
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
            assertTrue(structure.get(store).isSupplied(), store.name());
            assertSame(sources.get(store), boot.targetOf(store).dataSource());
        }
        assertEquals(structure, DbStructureStore.recorded().orElseThrow());

        T10Databases databases = start(boot);
        assertTrue(InstallationIdentity.consistent(databases), "Settled: the three carry one installation");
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
    @DisplayName("The first start never puts new databases beside an installation's — but takes back its three")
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

    // ===== Afterwards =====

    @Test
    @DisplayName("Once recorded, what the application's code describes changes nothing — it is said")
    void hostChangeIsIgnoredAndSaid() {
        DbStructure recorded = new DbStructure(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT),
                DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT));
        DbStructureStore.record(recorded);
        given.put(T10Databases.ACCOUNTS, new DbTarget(DbConfig.update(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432,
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

    /** An installation on the application's pools, one account in it. */
    private record Running(StructureBoot boot, T10Databases databases, String installation, String idUser) {
    }

    private Running running() throws SQLException {
        giveAll(IsolatedDatabases.newSources());
        StructureBoot boot = boot();
        T10Databases databases = start(boot);
        String idUser = "deplace-" + UUID.randomUUID();
        IsolatedDatabases.execute(databases, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                idUser, idUser + "@example.com");
        return new Running(boot, databases, InstallationIdentity.current(databases).orElseThrow(), idUser);
    }

    /**
     * Validated from the screen: the accounts to a server, filled from an archive of this installation;
     * the configuration to the same server, started empty.
     */
    private DbMove validatedMove(Running running, Server server) {
        DbPlace accounts = DbPlace.internal(h2Remote(server, "comptes", "Pw-Comptes-2026"), DbPlace.Origin.SCREEN);
        DbPlace configuration = DbPlace.internal(h2Remote(server, "reglages", "Pw-Reglages-2026"), DbPlace.Origin.SCREEN);
        DbMove move = new DbMove(new DbMove.StoreMove(accounts, DbMove.Content.IMPORT), null,
                new DbMove.StoreMove(configuration, DbMove.Content.EMPTY), running.installation(),
                running.installation(), System.currentTimeMillis());
        Function<DbStore, DatabaseTransferService> transfers = transfers(running.databases());
        T10Archive source = T10Archive.read(T10Archive.write(ArchiveFormat.ZIP, transfers, running.installation(),
                ARCHIVE_PASSPHRASE));

        byte[] archive = StructureMoves.prepare(running.databases(), transfers, move, source, ARCHIVE_PASSPHRASE.clone(),
                ArchiveFormat.TAR_GZ, PASSPHRASE.clone());

        assertEquals(running.installation(), T10Archive.read(archive).installationId(), "The archive is taken first");
        assertEquals(Set.of(T10Databases.ACCOUNTS), PendingRestore.deposited());
        StructureMoves.arm(move);
        return move;
    }

    @Test
    @DisplayName("A move waits for the next start, which applies it: the archive restored, the structure changed")
    void moveIsAppliedAtTheNextStart() throws Exception {
        Running running = running();
        Server server = h2Server();
        DbConfig accountsTarget = h2Remote(server, "comptes", "Pw-Comptes-2026");
        assertEquals(StructureMoves.Held.EMPTY, StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget,
                running.boot().structure(), running.databases()).held());
        validatedMove(running, server);
        assertTrue(running.boot().structure().get(T10Databases.ACCOUNTS).isSupplied(), "Nothing changes before the restart");

        StructureBoot next = boot();
        DbStructure structure = next.structure();
        assertEquals(DatabaseType.H2_REMOTE, structure.get(T10Databases.ACCOUNTS).config().type());
        assertTrue(structure.get(T10Databases.VAULT).isSupplied(), "A database the move does not name stays");
        T10Databases databases = open(next);
        assertTrue(next.settle(databases, transfers(databases)), "A restore was applied");

        assertTrue(hasUser(databases, running.idUser()), "The accounts came with the archive");
        assertTrue(InstallationIdentity.consistent(databases));
        assertEquals(running.installation(), InstallationIdentity.current(databases).orElseThrow());
        assertTrue(DbStructureStore.pendingMove().isEmpty(), "Applied once");
        assertFalse(DbStructureStore.hasPrevious());
        assertTrue(PendingRestore.deposited().isEmpty());
        DbStructure recorded = DbStructureStore.recorded().orElseThrow();
        assertEquals(accountsTarget, recorded.get(T10Databases.ACCOUNTS).config());
        assertNotNull(recorded.get(T10Databases.ACCOUNTS).seal());
        assertTrue(next.hostDifferences().stream()
                        .anyMatch(d -> d.store().equals(T10Databases.ACCOUNTS) && d.givesItsOwnPool()),
                "The application's pool, still given for the accounts, is no longer taken: " + next.hostDifferences());

        // What the screen says of the targets now.
        assertEquals(new StructureMoves.Inspection(StructureMoves.Held.SAME_DATABASE, running.installation()),
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, recorded, databases));
        DbStructure otherSeal = recorded.with(T10Databases.ACCOUNTS,
                recorded.get(T10Databases.ACCOUNTS).withSeal(UUID.randomUUID().toString()));
        assertEquals(StructureMoves.Held.OLDER_DATABASE,
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, otherSeal, databases).held());
        IsolatedDatabases elsewhere = IsolatedDatabases.create();
        InstallationIdentity.establish(elsewhere.databases, null, Map.of());
        assertEquals(new StructureMoves.Inspection(StructureMoves.Held.OTHER_INSTALLATION, running.installation()),
                StructureMoves.inspect(T10Databases.ACCOUNTS, accountsTarget, recorded, elsewhere.databases));
    }

    @Test
    @DisplayName("A move whose target no longer holds what it said is set aside at the start, with its reason")
    void moveRefusedAtStartIsSetAside() throws Exception {
        Running running = running();
        Server server = h2Server();
        DbMove keepOnEmpty = new DbMove(new DbMove.StoreMove(DbPlace.internal(h2Remote(server, "comptes",
                "Pw-Comptes-2026"), DbPlace.Origin.SCREEN), DbMove.Content.KEEP), null, null, running.installation(),
                running.installation(), 0L);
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
        assertTrue(DbStructureStore.recorded().orElseThrow().get(T10Databases.ACCOUNTS).isSupplied());
        assertFalse(DbStructureStore.hasPrevious());
        assertTrue(DbStructureStore.lastMoveRefusal().isPresent());
        assertTrue(PendingRestore.lastRefusal().isPresent());
        T10Databases after = start(boot());
        assertTrue(hasUser(after, running.idUser()), "The next start is the one before the move");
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

    // ===== The move the screen's choices make (decisions 19 and 21) =====

    private static T10Archive archiveOf(String installation) {
        return new T10Archive("0.0.144", java.time.Instant.now(), installation, "", "", new byte[0]);
    }

    private static StructureMoves.Planned planned(DbMove.Content content, String held) {
        return new StructureMoves.Planned(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.SCREEN), content, held);
    }

    private static Map<DbStore, StructureMoves.Planned> all(StructureMoves.Planned accounts,
                                                             StructureMoves.Planned vault,
                                                             StructureMoves.Planned configuration) {
        return Map.of(T10Databases.ACCOUNTS, accounts, T10Databases.VAULT, vault, T10Databases.CONFIGURATION, configuration);
    }

    @Test
    @DisplayName("Kept or imported in part, the databases stay this installation's; the archive has to be of it")
    void partialMoveStaysThisInstallation() {
        String here = UUID.randomUUID().toString();
        String there = UUID.randomUUID().toString();
        Map<DbStore, StructureMoves.Planned> accounts = Map.of(T10Databases.ACCOUNTS, planned(DbMove.Content.IMPORT, null));

        StructureMoves.Plan plan = StructureMoves.plan(here, accounts, archiveOf(here), 0L);
        assertEquals(here, plan.move().installationId());
        assertEquals(here, plan.move().validatedOn());
        assertNull(StructureMoves.problem(plan.move(), archiveOf(here)));

        assertEquals(StructureMoves.PlanProblem.ARCHIVE_OF_ANOTHER_INSTALLATION,
                StructureMoves.plan(here, accounts, archiveOf(there), 0L).problem());
        assertEquals(StructureMoves.PlanProblem.NO_ARCHIVE, StructureMoves.plan(here, accounts, null, 0L).problem());
        assertEquals(StructureMoves.PlanProblem.NOTHING_MOVED, StructureMoves.plan(here, Map.of(), null, 0L).problem());
        assertEquals(StructureMoves.PlanProblem.INSTALLATIONS_MIXED, StructureMoves.plan(here,
                Map.of(T10Databases.VAULT, planned(DbMove.Content.KEEP, there)), null, 0L).problem(),
                "Another installation's database beside this one's");
    }

    @Test
    @DisplayName("Another installation takes the three places together: kept, imported, or both — the move leaves it")
    void anotherInstallationTakesTheThreePlaces() {
        String here = UUID.randomUUID().toString();
        String there = UUID.randomUUID().toString();

        StructureMoves.Plan imported = StructureMoves.plan(here, all(planned(DbMove.Content.IMPORT, null),
                planned(DbMove.Content.IMPORT, null), planned(DbMove.Content.IMPORT, null)), archiveOf(there), 0L);
        assertEquals(there, imported.move().installationId());
        assertEquals(here, imported.move().validatedOn());
        assertNull(StructureMoves.problem(imported.move(), archiveOf(there)));

        StructureMoves.Plan mixed = StructureMoves.plan(here, all(planned(DbMove.Content.KEEP, there),
                planned(DbMove.Content.IMPORT, null), planned(DbMove.Content.EMPTY, null)), archiveOf(there), 0L);
        assertEquals(there, mixed.move().installationId());
        assertEquals(StructureMoves.PlanProblem.ARCHIVE_OF_ANOTHER_INSTALLATION, StructureMoves.plan(here,
                all(planned(DbMove.Content.KEEP, there), planned(DbMove.Content.IMPORT, null),
                        planned(DbMove.Content.EMPTY, null)), archiveOf(here), 0L).problem());

        StructureMoves.Plan empty = StructureMoves.plan(here, all(planned(DbMove.Content.EMPTY, null),
                planned(DbMove.Content.EMPTY, null), planned(DbMove.Content.EMPTY, null)), null, 0L);
        assertEquals(here, empty.move().installationId(), "Three empty databases: a new installation at the start");

        // A move that would leave one database of this installation beside another's is no move.
        assertThrows(IllegalArgumentException.class, () -> new DbMove(new DbMove.StoreMove(DbPlace.internal(
                DbConfig.h2Local(), DbPlace.Origin.SCREEN), DbMove.Content.KEEP), null, null, there, here, 0L));
    }

    @Test
    @DisplayName("The three databases of another installation, kept where they are: taken over at the next start")
    void anotherInstallationsDatabasesAreTakenOver() throws Exception {
        Running running = running();
        Server server = h2Server();
        Map<DbStore, DbConfig> targets = Map.of(
                T10Databases.ACCOUNTS, h2Remote(server, "comptes", "Pw-Comptes-2026"),
                T10Databases.VAULT, h2Remote(server, "coffre", "Pw-Coffre-2026"),
                T10Databases.CONFIGURATION, h2Remote(server, "reglages", "Pw-Reglages-2026"));
        // Another installation, on the server, with an account of its own.
        T10Databases there = T10Databases.decidedAtFirstUse(store -> new DbTarget(targets.get(store)));
        opened.add(there);
        InstallationIdentity.establish(there, null, Map.of());
        String thereInstallation = InstallationIdentity.current(there).orElseThrow();
        String thereUser = "ailleurs-" + UUID.randomUUID();
        IsolatedDatabases.execute(there, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)",
                thereUser, thereUser + "@example.com");
        Map<DbStore, StructureMoves.Planned> planned = new HashMap<>();
        for (DbStore store : T10Databases.STORES) {
            StructureMoves.Inspection found = StructureMoves.inspect(store, targets.get(store),
                    running.boot().structure(), running.databases());
            assertEquals(StructureMoves.Held.OTHER_INSTALLATION, found.held());
            planned.put(store, new StructureMoves.Planned(DbPlace.internal(targets.get(store), DbPlace.Origin.SCREEN),
                    DbMove.Content.KEEP, found.installationId()));
        }
        assertEquals(StructureMoves.PlanProblem.INSTALLATIONS_MIXED, StructureMoves.plan(running.installation(),
                Map.of(T10Databases.ACCOUNTS, planned.get(T10Databases.ACCOUNTS)), null, 0L).problem(),
                "One of them alone is refused");
        DbMove move = StructureMoves.plan(running.installation(), planned, null, 0L).move();
        StructureMoves.prepare(running.databases(), transfers(running.databases()), move, null, null, ArchiveFormat.ZIP,
                PASSPHRASE.clone());
        StructureMoves.arm(move);

        StructureBoot next = boot();
        assertFalse(next.structure().get(T10Databases.VAULT).isSupplied(), "Applied: "
                + DbStructureStore.lastMoveRefusal().orElse(""));
        T10Databases databases = start(next);

        assertEquals(thereInstallation, InstallationIdentity.current(databases).orElseThrow());
        assertTrue(InstallationIdentity.consistent(databases));
        assertTrue(hasUser(databases, thereUser));
        assertFalse(hasUser(databases, running.idUser()), "This installation's databases are no longer used");
    }
}
