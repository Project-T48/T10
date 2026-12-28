package com.projectt48.T10.security;

import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The codes a client without a browser hands its steps over with. */
class HandOffRegistryTest {

    @Test
    @DisplayName("A code as long as a rescue key, found typed with spaces or dashes")
    void codeIsFoundAsTyped() {
        HandOffRegistry.HandOff handOff = HandOffRegistry.open("T11", new FakeHttpSession(), HandOffStep.PASSKEY);

        assertEquals(15, handOff.code().length());
        String typed = handOff.code().substring(0, 5) + "-" + handOff.code().substring(5, 10) + " "
                + handOff.code().substring(10);
        assertSame(handOff, HandOffRegistry.byCode(typed).orElseThrow());
        HandOffRegistry.close(handOff);
        assertTrue(HandOffRegistry.byCode(handOff.code()).isEmpty());
    }

    @Test
    @DisplayName("A session handing a second step over keeps its code: the browser goes on with it")
    void oneCodePerSession() {
        HttpSession session = new FakeHttpSession();
        HandOffRegistry.HandOff first = HandOffRegistry.open("T11", session, HandOffStep.PASSKEY);
        HandOffRegistry.done(first);

        HandOffRegistry.HandOff second = HandOffRegistry.open("T11", session, HandOffStep.PENDING_ORDERS);

        assertSame(first, second);
        assertEquals(HandOffStep.PENDING_ORDERS, second.step());
        assertEquals(HandOffRegistry.Status.WAITING, second.status());
        assertNotEquals(first.code(), HandOffRegistry.open("T11", new FakeHttpSession(), HandOffStep.PASSKEY).code());
    }

    @Test
    @DisplayName("Asked too fast, the client is told to slow down and its pace grows; on time, it hears where it stands")
    void pollKeepsThePace() {
        HandOffRegistry.HandOff handOff = HandOffRegistry.open("T11", new FakeHttpSession(), HandOffStep.PASSKEY);
        long now = System.currentTimeMillis();

        assertEquals(HandOffRegistry.PollAnswer.PENDING, HandOffRegistry.poll(handOff.pollId(), now));
        assertEquals(HandOffRegistry.PollAnswer.SLOW_DOWN, HandOffRegistry.poll(handOff.pollId(), now + 1_000));
        assertEquals(HandOffRegistry.POLL_INTERVAL_SECONDS + 5, handOff.interval());

        HandOffRegistry.failed(handOff, new AuthResult.Blocked(-1));
        assertEquals(HandOffRegistry.PollAnswer.FAILED, HandOffRegistry.poll(handOff.pollId(), now + 20_000));
        assertInstanceOf(AuthResult.Blocked.class, handOff.failure());
    }

    @Test
    @DisplayName("Said not to be theirs by whoever holds the browser, the code opens nothing more and the client is told no")
    void refused() {
        HandOffRegistry.HandOff handOff = HandOffRegistry.open("T11", new FakeHttpSession(), HandOffStep.PASSKEY);

        com.projectt48.T10.api.HandOff.refuse(handOff.code());

        assertEquals(HandOffRegistry.PollAnswer.FAILED, HandOffRegistry.poll(handOff.pollId(), System.currentTimeMillis()));
        assertInstanceOf(AuthResult.InvalidCredentials.class, handOff.failure());
    }

    @Test
    @DisplayName("Ten minutes on, the code is over")
    void codeExpires() {
        HandOffRegistry.HandOff handOff = HandOffRegistry.open("T11", new FakeHttpSession(), HandOffStep.PASSKEY);
        long later = System.currentTimeMillis() + HandOffRegistry.LIFETIME_SECONDS * 1000L + 1;

        assertEquals(HandOffRegistry.PollAnswer.EXPIRED, HandOffRegistry.poll(handOff.pollId(), later));
        assertTrue(HandOffRegistry.byPollId(handOff.pollId()).isEmpty());
    }
}
