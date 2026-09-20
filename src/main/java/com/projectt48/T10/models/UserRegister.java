package com.projectt48.T10.models;

public class UserRegister {
    private String email = "";
    private String username = "";
    private String password = "";
    private String confirmPassword = "";
    private boolean useOtp;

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

    /**
     * Whether a second factor is being set up along with the account — the choice made on the form,
     * carried here so the screen that shows the QR code (and the one that does not) reads it from
     * the same object as the rest (see view.part.AccountCreateForm).
     */
    public boolean isUseOtp() {
        return useOtp;
    }

    public void setUseOtp(boolean useOtp) {
        this.useOtp = useOtp;
    }
}
