package com.projectt48.T10.records;

/**
 * A request whose document has been taken out of the table to be shown to the owner of the address
 * (see AccountVerifiedService#consumeDetails).
 */
public record ConsumedRequest(StoredAccountRequest request, PendingAccount document) {

    /** The realm the account would be created on. */
    public String realmId() {
        return request.realmId();
    }

    public String email() {
        return request.email();
    }

    public String idRequest() {
        return request.idRequest();
    }
}
