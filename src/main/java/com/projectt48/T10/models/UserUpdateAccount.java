package com.projectt48.T10.models;



import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;

public class UserUpdateAccount implements Serializable {
    private @Nullable String password = null;
    private @Nullable String confirmPassword = null;
    private @Nonnull String idUser = "";
    private @Nullable String twoFactorSecret = null;
    private @Nullable String username = null;

    public @Nullable String getPassword() {
        return password;
    }

    public void setPassword(@Nullable String password) {
        this.password = password;
    }

    public @Nullable String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(@Nullable String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }

    public @Nonnull String getIdUser() {
        return idUser;
    }

    public void setIdUser(@Nonnull String idUser) {
        this.idUser = idUser;
    }

    public @Nullable String getTwoFactorSecret() {
        return twoFactorSecret;
    }

    public void setTwoFactorSecret(@Nullable String twoFactorSecret) {
        this.twoFactorSecret = twoFactorSecret;
    }

    public @Nullable String getUsername() {
        return username;
    }

    public void setUsername(@Nullable String username) {
        this.username = username;
    }
}
