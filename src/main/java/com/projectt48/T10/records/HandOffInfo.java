package com.projectt48.T10.records;

import com.projectt48.T10.enums.HandOffStep;
import jakarta.annotation.Nullable;

/**
 * A step a client without a browser handed over, as the page taking it sees it (api.HandOff).
 *
 * @param realmId the realm the client logs into
 * @param step what the browser is to do
 * @param expiresAt when the code stops working, epoch milliseconds
 * @param waiting whether the step is still to be done — false once done, or refused for good: the
 * client hears which
 * @param client the program asking, as it described itself, or null: nothing proves it
 * @param openedAt when it began, epoch milliseconds: a code somebody sends was asked for by somebody else
 */
public record HandOffInfo(String realmId, HandOffStep step, long expiresAt, boolean waiting, @Nullable String client,
                          long openedAt) {
}
