package com.projectt48.T10.db;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The container a set of exports, or a backup archive, is written in (docs/PLAN-STRUCTURE-BASES.md):
 * chosen on the screen. Every system opens both — entries named with {@code /}, plain ASCII, no
 * directory, no path leaving the archive. T10 only writes it: an archive is never imported, its files
 * are (decision 33).
 */
public enum ArchiveFormat {

    /** With the JDK alone: what Windows opens without a tool. */
    ZIP(".zip", "application/zip") {
        @Override
        void write(Map<String, Path> entries, Instant created, OutputStream out) throws IOException {
            ZipOutputStream zip = new ZipOutputStream(out);
            for (Map.Entry<String, Path> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                // The UTC time, not only the DOS one read in the reader's time zone.
                zipEntry.setLastModifiedTime(FileTime.from(created));
                zip.putNextEntry(zipEntry);
                Files.copy(entry.getValue(), zip);
                zip.closeEntry();
            }
            zip.finish();
        }
    },

    /** Gzipped tar: what Linux opens without a tool. */
    TAR_GZ(".tar.gz", "application/gzip") {
        @Override
        void write(Map<String, Path> entries, Instant created, OutputStream out) throws IOException {
            GZIPOutputStream gzip = new GZIPOutputStream(out);
            TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip);
            // Beyond 8 GB an entry needs the POSIX extension: the transfer limit allows 16.
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (Map.Entry<String, Path> entry : entries.entrySet()) {
                TarArchiveEntry tarEntry = new TarArchiveEntry(entry.getKey());
                tarEntry.setSize(Files.size(entry.getValue()));
                tarEntry.setModTime(FileTime.from(created));
                // Read by its owner only, wherever it is unpacked: it holds the installation's data.
                tarEntry.setMode(0100600);
                tar.putArchiveEntry(tarEntry);
                Files.copy(entry.getValue(), tar);
                tar.closeArchiveEntry();
            }
            tar.finish();
            gzip.finish();
        }
    };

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

    /** Writes {@code entries} — name in the archive to the file it holds —, in their order, as one archive. */
    abstract void write(Map<String, Path> entries, Instant created, OutputStream out) throws IOException;
}
