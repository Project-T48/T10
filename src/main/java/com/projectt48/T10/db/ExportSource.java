package com.projectt48.T10.db;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where a data export is read from, pushed into whatever reads it (ExportStream): a file, a locked
 * file decrypted on the way (LockedExport#unlocking), or — for the tests — a text.
 */
@FunctionalInterface
public interface ExportSource {

    /** Writes the export's bytes into {@code out}, in their order. */
    void copyTo(OutputStream out) throws IOException;

    /**
     * A plain file — refused at once when it does not read, or is larger than the transfer limit.
     *
     * @throws IllegalStateException if it does not read, or is too large
     */
    static ExportSource of(Path file) {
        if (file == null || !Files.isReadable(file)) {
            throw new IllegalStateException("[T10] Import file unreadable: " + file);
        }
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Import file unreadable: " + e.getMessage(), e);
        }
        long max = TransferLimit.maxBytes();
        if (size > max) {
            throw TransferLimit.tooLarge("Import file", size, max);
        }
        return out -> Files.copy(file, out);
    }

    /** An export held as text. */
    static ExportSource of(String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return out -> out.write(bytes);
    }
}
