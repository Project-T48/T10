package com.projectt48.T10.testing;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mail server small enough to read, on this machine and on a port of its own: it keeps what it is
 * given and refuses what it is told to.
 */
public final class FakeSmtpServer implements AutoCloseable {

    public static final String USER = "sender";
    public static final String PASSWORD = "fake-smtp-password";

    /** One message as received: the envelope's recipient and the raw content. */
    public record Received(String from, String to, String data) {

        /** A header, unfolded and decoded. */
        public String header(String name) {
            String head = data.substring(0, data.indexOf("\n\n")).replaceAll("\n[ \t]+", " ");
            return head.lines().filter(line -> line.regionMatches(true, 0, name + ":", 0, name.length() + 1))
                    .map(line -> decodeWords(line.substring(name.length() + 1).strip())).findFirst().orElse(null);
        }

        /** The text of a part of this type — the message's own when it has no parts. */
        public String part(String type) {
            Matcher boundary = Pattern.compile("boundary=\"([^\"]+)\"").matcher(data);
            String[] parts = boundary.find() ? data.split(Pattern.quote("--" + boundary.group(1))) : new String[]{data};
            for (String part : parts) {
                String clean = part.strip();
                int end = clean.indexOf("\n\n");
                if (end > 0 && clean.substring(0, end).toLowerCase().contains("content-type: " + type)) {
                    return decodeBody(clean.substring(0, end).toLowerCase(), clean.substring(end + 2));
                }
            }
            return null;
        }

        /** The eight digits the message carries, null when none. */
        public String code() {
            Matcher code = Pattern.compile("(?<!\\d)\\d{8}(?!\\d)").matcher(part("text/plain"));
            return code.find() ? code.group() : null;
        }

        private static String decodeBody(String head, String body) {
            if (head.contains("base64")) {
                return new String(Base64.getMimeDecoder().decode(body), StandardCharsets.UTF_8);
            }
            return head.contains("quoted-printable") ? quoted(body.replaceAll("=\n", ""), false) : body;
        }

        private static String decodeWords(String value) {
            Matcher word = Pattern.compile("=\\?utf-8\\?([bq])\\?([^?]*)\\?=", Pattern.CASE_INSENSITIVE)
                    .matcher(value.replaceAll("\\?=\\s+=\\?", "?==?"));
            return word.replaceAll(found -> Matcher.quoteReplacement(found.group(1).equalsIgnoreCase("b")
                    ? new String(Base64.getDecoder().decode(found.group(2)), StandardCharsets.UTF_8)
                    : quoted(found.group(2), true)));
        }

        private static String quoted(String text, boolean header) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '=' && i + 2 < text.length()) {
                    out.write(Integer.parseInt(text.substring(i + 1, i + 3), 16));
                    i += 2;
                } else {
                    out.write(header && c == '_' ? ' ' : c);
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private final ServerSocket listening;
    private final SSLContext tls;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile String refusedRecipient;
    private volatile boolean refusesMessages;
    private volatile boolean closed;

    /** In clear, on any free port. */
    public FakeSmtpServer() {
        this(null);
    }

    /** @param tls what STARTTLS is offered with, null not to offer it */
    public FakeSmtpServer(SSLContext tls) {
        this.tls = tls;
        try {
            this.listening = new ServerSocket(0, 20, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!closed) {
                try {
                    Socket client = listening.accept();
                    Thread.ofVirtual().start(() -> talk(client));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    public int port() {
        return listening.getLocalPort();
    }

    public List<Received> received() {
        return received;
    }

    /** The messages to this address, waiting for the background ones to arrive. */
    public Received awaitTo(String address, int count) {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            List<Received> found = received.stream().filter(mail -> mail.to().equalsIgnoreCase(address)).toList();
            if (found.size() >= count) {
                return found.get(count - 1);
            }
            pause(20);
        }
        throw new AssertionError("No message number " + count + " to " + address + " within 10 s: " + received.size()
                + " received in all.");
    }

    /** The last code sent to this address, whatever else was: an alert may come first. */
    public String awaitCode(String address) {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            String code = received.stream().filter(mail -> mail.to().equalsIgnoreCase(address)).map(Received::code)
                    .filter(java.util.Objects::nonNull).reduce((first, last) -> last).orElse(null);
            if (code != null) {
                return code;
            }
            pause(20);
        }
        throw new AssertionError("No code to " + address + " within 10 s.");
    }

    /** How many came to this address once the background had time to send more. */
    public int countTo(String address) {
        pause(400);
        return (int) received.stream().filter(mail -> mail.to().equalsIgnoreCase(address)).count();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void refuseRecipient(String address) {
        this.refusedRecipient = address;
    }

    public void refuseMessages(boolean refuses) {
        this.refusesMessages = refuses;
    }

    private void talk(Socket plain) {
        try (Socket first = plain) {
            Socket socket = first;
            BufferedReader in = reader(socket);
            OutputStream out = socket.getOutputStream();
            say(out, "220 fake ESMTP");
            String from = null;
            String to = null;
            boolean known = false;
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String verb = line.toUpperCase();
                if (verb.startsWith("EHLO")) {
                    say(out, "250-fake");
                    if (tls != null && !(socket instanceof SSLSocket)) {
                        say(out, "250-STARTTLS");
                    }
                    say(out, "250 AUTH PLAIN");
                } else if (verb.startsWith("STARTTLS") && tls != null) {
                    say(out, "220 go ahead");
                    SSLSocket secured = (SSLSocket) tls.getSocketFactory().createSocket(socket, "localhost",
                            socket.getPort(), true);
                    secured.setUseClientMode(false);
                    secured.startHandshake();
                    socket = secured;
                    in = reader(socket);
                    out = socket.getOutputStream();
                } else if (verb.startsWith("AUTH PLAIN")) {
                    String given = line.length() > 11 ? line.substring(11) : null;
                    if (given == null) {
                        say(out, "334 ");
                        given = in.readLine();
                    }
                    known = new String(Base64.getDecoder().decode(given), StandardCharsets.UTF_8)
                            .endsWith("\0" + USER + "\0" + PASSWORD);
                    say(out, known ? "235 ok" : "535 wrong user or password");
                } else if (verb.startsWith("MAIL FROM:")) {
                    from = address(line);
                    say(out, known ? "250 ok" : "530 authentication required");
                } else if (verb.startsWith("RCPT TO:")) {
                    to = address(line);
                    say(out, to.equalsIgnoreCase(refusedRecipient) ? "550 no such user" : "250 ok");
                } else if (verb.startsWith("DATA")) {
                    say(out, "354 go");
                    StringBuilder data = new StringBuilder();
                    for (String said = in.readLine(); said != null && !said.equals("."); said = in.readLine()) {
                        data.append(said.startsWith("..") ? said.substring(1) : said).append('\n');
                    }
                    if (refusesMessages) {
                        say(out, "554 refused");
                    } else {
                        received.add(new Received(from, to, data.toString()));
                        say(out, "250 taken");
                    }
                } else if (verb.startsWith("QUIT")) {
                    say(out, "221 bye");
                    return;
                } else {
                    say(out, "250 ok");
                }
            }
        } catch (IOException | RuntimeException gone) {
            // The client left, or refused our certificate: what the tests look at is on its side.
        }
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    private static String address(String line) {
        return line.substring(line.indexOf('<') + 1, line.indexOf('>'));
    }

    private static void say(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Override
    public void close() {
        this.closed = true;
        try {
            listening.close();
        } catch (IOException e) {
            // Closed all the same.
        }
    }
}
