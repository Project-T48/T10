package com.projectt48.T10.db;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The container a T10 archive is written in (docs/PLAN-STRUCTURE-BASES.md): chosen on the structure
 * screen, read back whatever it is. Every system opens both — entries named with {@code /}, plain
 * ASCII, no directory, no path leaving the archive; a reader takes the entries it expects and
 * refuses any other.
 */
public enum ArchiveFormat {

    /** With the JDK alone: what Windows opens without a tool. */
    ZIP(".zip", "application/zip") {
        @Override
        void write(Map<String, byte[]> entries, Instant created, OutputStream out) throws IOException {
            ZipOutputStream zip = new ZipOutputStream(out);
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                // The UTC time, not only the DOS one read in the reader's time zone.
                zipEntry.setLastModifiedTime(FileTime.from(created));
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
            zip.finish();
        }

        @Override
        Map<String, byte[]> read(InputStream in, Set<String> expected) throws IOException {
            Map<String, byte[]> entries = new LinkedHashMap<>();
            ZipInputStream zip = new ZipInputStream(in);
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                take(entries, expected, entry.getName(), entry.isDirectory(), zip);
            }
            return entries;
        }
    },

    /** Gzipped tar: what Linux opens without a tool. */
    TAR_GZ(".tar.gz", "application/gzip") {
        @Override
        void write(Map<String, byte[]> entries, Instant created, OutputStream out) throws IOException {
            GZIPOutputStream gzip = new GZIPOutputStream(out);
            TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip);
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                TarArchiveEntry tarEntry = new TarArchiveEntry(entry.getKey());
                tarEntry.setSize(entry.getValue().length);
                tarEntry.setModTime(FileTime.from(created));
                // Read by its owner only, wherever it is unpacked: it holds the installation's data.
                tarEntry.setMode(0100600);
                tar.putArchiveEntry(tarEntry);
                tar.write(entry.getValue());
                tar.closeArchiveEntry();
            }
            tar.finish();
            gzip.finish();
        }

        @Override
        Map<String, byte[]> read(InputStream in, Set<String> expected) throws IOException {
            Map<String, byte[]> entries = new LinkedHashMap<>();
            TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(in));
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (!entry.isFile() && !entry.isDirectory()) {
                    throw new IOException("entry of a kind an archive of T10 does not hold: " + entry.getName());
                }
                take(entries, expected, entry.getName(), entry.isDirectory(), tar);
            }
            return entries;
        }
    };

    /** The most one entry may hold: an export's own limit, far above an installation's data. */
    static final long MAX_ENTRY_BYTES = DatabaseTransferService.MAX_IMPORT_BYTES;

    private final String extension;
    private final String mediaType;

    ArchiveFormat(String extension, String mediaType) {
        this.extension = extension;
        this.mediaType = mediaType;
    }

    /** What the file name ends with. */
    public String extension() {
        return extension;
    }

    /** The type the download is sent with. */
    public String mediaType() {
        return mediaType;
    }

    /** Writes {@code entries}, in their order, as one archive. */
    abstract void write(Map<String, byte[]> entries, Instant created, OutputStream out) throws IOException;

    /**
     * The entries of an archive, each one of {@code expected} and there once.
     *
     * @throws IOException if an entry is not one of them, is there twice, or is too large
     */
    abstract Map<String, byte[]> read(InputStream in, Set<String> expected) throws IOException;

    /** The format of an archive, from its first bytes — whatever its name says. */
    static Optional<ArchiveFormat> detect(byte[] content) {
        if (content.length >= 4 && content[0] == 'P' && content[1] == 'K' && content[2] == 3 && content[3] == 4) {
            return Optional.of(ZIP);
        }
        if (content.length >= 2 && (content[0] & 0xff) == 0x1f && (content[1] & 0xff) == 0x8b) {
            return Optional.of(TAR_GZ);
        }
        return Optional.empty();
    }

    /** One entry read, by its exact name only: nothing is ever written where the archive says. */
    private static void take(Map<String, byte[]> entries, Set<String> expected, String name, boolean directory,
                             InputStream in) throws IOException {
        if (directory || !expected.contains(name)) {
            throw new IOException("unexpected entry in the archive: " + name);
        }
        if (entries.containsKey(name)) {
            throw new IOException("entry present twice in the archive: " + name);
        }
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_ENTRY_BYTES) {
                throw new IOException("entry too large: " + name + ", at most " + MAX_ENTRY_BYTES + " bytes");
            }
            content.write(buffer, 0, read);
        }
        entries.put(name, content.toByteArray());
    }
}
