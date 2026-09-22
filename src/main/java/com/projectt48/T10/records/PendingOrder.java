package com.projectt48.T10.records;

import com.projectt48.T10.enums.PendingOrderType;

/**
 * An order an account placed for its next connection (see userPendingOrder).
 *
 * @param createdAt when it was asked for — epoch millis. What its delay is counted from, and the
 *                  delay is the realm's own retention for a registration document
 *                  ({@code AutomaticDeleteVerifiedAccount}): an order that sleeps is a latent
 *                  grant, and that is the judgement a host has already made about how long a thing
 *                  half-done may wait
 */
public record PendingOrder(String idUser, String realmId, PendingOrderType type, long createdAt) {
}
