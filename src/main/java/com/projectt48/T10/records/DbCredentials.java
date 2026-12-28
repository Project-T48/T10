package com.projectt48.T10.records;

import java.io.Serializable;

/** Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another. */
public record DbCredentials(String filePasswordHex, String userPassword) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "DbCredentials[filePasswordHex=" + (filePasswordHex == null ? "null" : "******") + ", userPassword=" + (userPassword == null ? "null" : "******") + "]";
    }
}