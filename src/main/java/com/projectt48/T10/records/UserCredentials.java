package com.projectt48.T10.records;

public record UserCredentials(String idUser, String username, String password, String twoFactorSecret) {
    @Override
    public String toString() {
        return "UserCredentials{" +
                "idUser='" + idUser + '\'' +
                '}';
    }
}
