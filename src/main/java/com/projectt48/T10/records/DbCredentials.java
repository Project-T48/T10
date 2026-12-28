package com.projectt48.T10.records;

import java.io.Serializable;

public record DbCredentials(String filePasswordHex, String userPassword) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "DbCredentials[filePasswordHex=" + (filePasswordHex == null ? "null" : "******") + ", userPassword=" + (userPassword == null ? "null" : "******") + "]";
    }
}