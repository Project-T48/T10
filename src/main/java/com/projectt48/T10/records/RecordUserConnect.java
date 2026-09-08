package com.projectt48.T10.records;

public record RecordUserConnect(String idUser, String username, String password, String twoFactorSecret) {
    @Override
    public String toString() {
        return "RecordUserConnect{" +
                "idUser='" + idUser + '\'' +
                '}';
    }
}
