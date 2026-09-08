package com.projectt48.T10.models;

public class UserRegister {
    private String email = "";
    private String username = "";
    private String password = "";
    private String confirmPassword = "";

    // Getters/setters required by Vaadin's JavaBean reflection-based binding.
    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }
}