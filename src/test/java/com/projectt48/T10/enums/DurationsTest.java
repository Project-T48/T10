package com.projectt48.T10.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The lengths offered on screen, in the milliseconds they are stored and compared in. */
class DurationsTest {

    @Test
    @DisplayName("A block lasts what its name says; without an end it is -1")
    void blocks() {
        assertEquals(0L, BlockDuration.UNBLOCK.getMillis());
        assertEquals(3_600_000L, BlockDuration.ONE_HOUR.getMillis());
        assertEquals(86_400_000L, BlockDuration.ONE_DAY.getMillis());
        assertEquals(604_800_000L, BlockDuration.SEVEN_DAYS.getMillis());
        assertEquals(2_592_000_000L, BlockDuration.THIRTY_DAYS.getMillis());
        assertEquals(-1L, BlockDuration.PERMANENT.getMillis());
    }

    @Test
    @DisplayName("A password lasts its days to the millisecond")
    void passwords() {
        long days90 = 7_776_000_000L;
        assertFalse(PasswordRotation.DAYS_90.hasExpired(1_000, 1_000 + days90 - 1));
        assertTrue(PasswordRotation.DAYS_90.hasExpired(1_000, 1_000 + days90));
        assertFalse(PasswordRotation.NONE.hasExpired(0, Long.MAX_VALUE));
    }

    @Test
    @DisplayName("A session's idle life says the same in its three units")
    void sessions() {
        for (SessionTimeout timeout : SessionTimeout.values()) {
            assertEquals(timeout.getMinutes() * 60_000L, timeout.getMillis());
            assertEquals(timeout.getMinutes() * 60, timeout.getSeconds());
        }
    }
}
