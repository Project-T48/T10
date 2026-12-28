package com.projectt48.T10.internal;

import com.projectt48.T10.records.PendingAccount;

/**
 * A request whose document has been taken out of the table to be shown to the owner of the address
 * (see AccountVerifiedService#consumeDetails). The application holds it closed: ConsumedRequest.
 */
public record ConsumedDocument(StoredAccountRequest request, PendingAccount document) {

    public String email() {
        return request.email();
    }

    public String idRequest() {
        return request.idRequest();
    }
}
