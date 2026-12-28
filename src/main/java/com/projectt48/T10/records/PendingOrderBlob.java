package com.projectt48.T10.records;

import java.io.Serializable;
import java.util.List;

/**
 * What T10 keeps about an order between two connections, sealed in userPendingOrder.blobOrder: one
 * document, so that remembering something more is a new component here, not a new column. A
 * component a document written before it does not carry reads as its empty value.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param keysShown the rescue keys a key order showed and that are not noted yet — shown again, the
 * same, until they are
 */
public record PendingOrderBlob(List<String> keysShown) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "PendingOrderBlob[" + keysShown.size() + " keys]";
    }

    /** An order that has nothing kept yet. */
    public static final PendingOrderBlob EMPTY = new PendingOrderBlob(List.of());

    public PendingOrderBlob {
        keysShown = keysShown == null ? List.of() : List.copyOf(keysShown);
    }

    public PendingOrderBlob withKeysShown(List<String> keys) {
        return new PendingOrderBlob(keys);
    }
}
