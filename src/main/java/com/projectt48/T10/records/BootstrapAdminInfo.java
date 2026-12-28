package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * What the bootstrap writes for the first administrator; its rescue keys come at its first login.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 */
public record BootstrapAdminInfo(String idUser, String realmId, String email, String password) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "BootstrapAdminInfo[idUser=" + idUser + ", realmId=" + realmId + ", email=" + email + ", password=" + (password == null ? "null" : "******") + "]";
    }
}
