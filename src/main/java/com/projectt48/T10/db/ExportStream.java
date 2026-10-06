package com.projectt48.T10.db;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A data export read as it arrives (docs/PLAN-STRUCTURE-BASES.md, decision 40): its bytes are pushed
 * in — from a file, or from fileLock as it decrypts the vault — and its statements handed out one at
 * a time, split on the semicolons outside quoted text, its {@code --} comments handed apart. Never the
 * whole file in memory, never more than the transfer limit.
 *
 * <p>It works on bytes: the characters it splits on are ASCII, and UTF-8 never uses an ASCII byte
 * inside another character.
 */
final class ExportStream extends OutputStream {

    /** What the statements and comments of an export go to, in their order. */
    interface Handler {

        /** A comment, without its {@code --}, stripped. */
        void comment(String text);

        /** A statement, without its semicolon. */
        void statement(String sql);
    }

    /** Thrown by a handler that has read what it needed: the rest of the export is not read. */
    static final class Stop extends RuntimeException {
        Stop() {
            super("stop", null, false, false);
        }
    }

    private final Handler handler;
    private final long maxBytes;
    private final String what;
    private final ByteArrayOutputStream current = new ByteArrayOutputStream();
    private final ByteArrayOutputStream comment = new ByteArrayOutputStream();
    private long received;
    private boolean inText;
    /** A quote seen inside text: it closes it, unless a second one follows. */
    private boolean quoteInText;
    /** A dash seen outside text: a comment if a second one follows. */
    private boolean dash;
    private boolean inComment;
    private boolean closed;
    /** What stopped the reading — kept for a pushing source that wraps what it is thrown. */
    private RuntimeException failure;

    private ExportStream(Handler handler, long maxBytes, String what) {
        this.handler = handler;
        this.maxBytes = maxBytes;
        this.what = what;
    }

    /**
     * Reads {@code source} through {@code handler}, whole or until the handler stops it.
     *
     * @param what what is read, for the messages: "Import of database 'accounts'"…
     * @throws IllegalStateException with the reason, if the source does not read, is larger than the
     * transfer limit, is not split as an export is, or the handler refuses it
     */
    static void read(ExportSource source, Handler handler, String what) {
        ExportStream stream = new ExportStream(handler, TransferLimit.maxBytes(), what);
        try {
            source.copyTo(stream);
            stream.close();
        } catch (LockedExport.LockedFileException e) {
            if (!stream.stoppedOrRethrow()) {
                throw new IllegalStateException("[T10] " + what + ": wrong passphrase, or locked file tampered with.", e);
            }
        } catch (IOException e) {
            if (!stream.stoppedOrRethrow()) {
                throw new IllegalStateException("[T10] " + what + ": the file does not read (" + e.getMessage() + ").", e);
            }
        } catch (RuntimeException e) {
            if (!stream.stoppedOrRethrow() && !(e instanceof Stop)) {
                throw e;
            }
        }
    }

    /**
     * Whether the handler stopped the reading itself — its own failure thrown instead, when the
     * source wrapped it into something else.
     */
    private boolean stoppedOrRethrow() {
        if (failure instanceof Stop) {
            return true;
        }
        if (failure != null) {
            throw failure;
        }
        return false;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[]{(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
        if (closed) {
            throw new IOException("stream closed");
        }
        if (failure != null) {
            throw failure;
        }
        try {
            received += length;
            if (received > maxBytes) {
                throw TransferLimit.tooLarge(what, received, maxBytes);
            }
            for (int i = offset; i < offset + length; i++) {
                accept(bytes[i]);
            }
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        }
    }

    private void accept(byte b) {
        if (inComment) {
            if (b == '\n') {
                endComment();
            } else {
                comment.write(b);
            }
            return;
        }
        if (inText) {
            if (!quoteInText) {
                current.write(b);
                quoteInText = b == '\'';
                return;
            }
            quoteInText = false;
            if (b == '\'') {
                // A doubled quote: still inside the text.
                current.write(b);
                return;
            }
            // The quote before closed the text: this byte is outside it.
            inText = false;
        }
        if (dash) {
            dash = false;
            if (b == '-') {
                inComment = true;
                comment.reset();
                current.write(' ');
                return;
            }
            current.write('-');
        }
        switch (b) {
            case '\'' -> {
                inText = true;
                current.write(b);
            }
            case '-' -> dash = true;
            case ';' -> emit();
            default -> current.write(b);
        }
    }

    private void emit() {
        String statement = current.toString(StandardCharsets.UTF_8);
        current.reset();
        handler.statement(statement);
    }

    private void endComment() {
        inComment = false;
        String text = comment.toString(StandardCharsets.UTF_8).strip();
        comment.reset();
        handler.comment(text);
    }

    /** The end of the export: what is pending is handed out. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (failure != null) {
            throw failure;
        }
        try {
            if (dash) {
                dash = false;
                current.write('-');
            }
            if (inComment) {
                endComment();
            }
            if (quoteInText) {
                quoteInText = false;
                inText = false;
            }
            if (inText) {
                throw new IllegalStateException("[T10] Import refused, nothing was written: a text is not terminated "
                        + "at the end of the file.");
            }
            String rest = current.toString(StandardCharsets.UTF_8);
            current.reset();
            if (!rest.isBlank()) {
                handler.statement(rest);
            }
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        }
    }
}
