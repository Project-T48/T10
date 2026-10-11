package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.I18n.getPath;

/**
 * The structure files of the test data folder (DbStructureStore), set aside for a test that writes
 * them and put back after it: the structure every other test of the fork starts on is not this test's.
 */
final class StructureFiles {

    private final Map<Path, byte[]> saved = new LinkedHashMap<>();

    private StructureFiles() {
    }

    static Path structureFile() {
        return structureDir().resolve("structure.json");
    }

    static Path moveFile() {
        return moveDir().resolve("move.json");
    }

    private static Path structureDir() {
        return Path.of(getPath(CommonDir.dbConf, null));
    }

    private static Path moveDir() {
        return Path.of(getPath(CommonDir.dbTargetConf, null));
    }

    /** Sets the files aside and leaves none: a first start, as far as the structure goes. */
    static StructureFiles setAside() {
        StructureFiles files = new StructureFiles();
        for (Path file : files()) {
            try {
                files.saved.put(file, Files.readAllBytes(file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        clear();
        return files;
    }

    /** Puts the files back as they were. */
    void putBack() {
        clear();
        saved.forEach((file, content) -> {
            try {
                Files.createDirectories(file.getParent());
                Files.write(file, content);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static List<Path> files() {
        List<Path> files = new java.util.ArrayList<>();
        for (String name : new String[]{"structure.json", "structure.previous.json", "left.json"}) {
            Path file = structureDir().resolve(name);
            if (Files.isRegularFile(file)) {
                files.add(file);
            }
        }
        if (Files.isDirectory(moveDir())) {
            try (Stream<Path> paths = Files.walk(moveDir())) {
                paths.filter(Files::isRegularFile).forEach(files::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return files;
    }

    private static void clear() {
        try {
            Files.deleteIfExists(structureDir().resolve("structure.json"));
            Files.deleteIfExists(structureDir().resolve("structure.previous.json"));
            Files.deleteIfExists(structureDir().resolve("left.json"));
            if (Files.isDirectory(moveDir())) {
                try (Stream<Path> paths = Files.walk(moveDir())) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
