package com.projectt48.T10.internal;

import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionActivationListener;
import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Telling a session of this start from one the container kept through a stop. */
public class ServerStartTest {

    @Test
    @DisplayName("A session of this start was stopped for nothing, one never signed in to neither")
    void currentStart() {
        HttpSession session = new FakeHttpSession();
        assertNull(ServerStart.stoppedFor(session));
        ServerStart.mark(session);
        assertNull(ServerStart.stoppedFor(session));
    }

    @Test
    @DisplayName("The mark survives what a container does to a session it keeps, and says when it was put away")
    void survivesTheContainer() throws Exception {
        HttpSession session = new FakeHttpSession();
        session.setAttribute("T10_SERVER_START", new ServerStart.Mark("another"));
        Object mark = session.getAttribute("T10_SERVER_START");
        ((HttpSessionActivationListener) mark).sessionWillPassivate(new HttpSessionEvent(session));

        ByteArrayOutputStream written = new ByteArrayOutputStream();
        new ObjectOutputStream(written).writeObject(mark);
        session.setAttribute("T10_SERVER_START",
                new ObjectInputStream(new ByteArrayInputStream(written.toByteArray())).readObject());

        assertTrue(ServerStart.stoppedFor(session).compareTo(ServerStart.SHORT_STOP) < 0);
        ServerStart.mark(session);
        assertNull(ServerStart.stoppedFor(session), "Taken over by this start");
    }

    /** A session of another start, for the tests of what becomes of it. */
    public static void openedBeforeAStopOf(HttpSession session, java.time.Duration stop) {
        session.setAttribute("T10_SERVER_START",
                new ServerStart.Mark("another", System.currentTimeMillis() - stop.toMillis()));
    }
}
