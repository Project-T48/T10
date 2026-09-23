package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * What the bootstrap writes for the first administrator; its rescue keys come at its first login.
 */
public record InfoAdminUser(String idUser, String realmId, String email, String password) implements Serializable {
}
