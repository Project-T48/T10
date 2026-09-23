package com.projectt48.T10.records;

import com.projectt48.T10.enums.PendingOrderType;

/**
 * An order an account placed for its next connection (see userPendingOrder).
 *
 * @param createdAt when it was asked for
 */
public record PendingOrder(String idUser, String realmId, PendingOrderType type, long createdAt) {
}
