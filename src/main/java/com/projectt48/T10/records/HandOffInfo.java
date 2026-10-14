package com.projectt48.T10.records;

import com.projectt48.T10.enums.HandOffStep;

/**
 * A step a client without a browser handed over, as the page taking it sees it (api.HandOff).
 *
 * @param realmId the realm the client logs into
 * @param step what the browser is to do
 * @param expiresAt when the code stops working, epoch milliseconds
 * @param waiting whether the step is still to be done — false once done, or refused for good: the
 * client hears which
 */
public record HandOffInfo(String realmId, HandOffStep step, long expiresAt, boolean waiting) {
}
