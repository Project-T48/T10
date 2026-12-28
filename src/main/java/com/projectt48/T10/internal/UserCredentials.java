package com.projectt48.T10.internal;

public record UserCredentials(String idUser, String username, String password, String twoFactorSecret) {
    @Override
    public String toString() {
        return "UserCredentials{" +
                "idUser='" + idUser + '\'' +
                '}';
    }
}
