package com.projectt48.T10.internal;

/**
 * A step T10 itself asks, beside the ones a realm declares (RegistrationStepsSupport): shown the
 * same way, offered once, optional — for the installation's administrator only.
 */
public enum T10Step {
    /** Replacing the derived address (admin@&lt;instance&gt;.t10.local) with a real one — Admin#changeInitialAdminEmail. */
    ADMIN_EMAIL("T10StepAdminEmailTitle"),
    /** Setting up the second factor (Otp). */
    ADMIN_OTP("T10StepAdminOtpTitle");

    private final String titleKey;

    T10Step(String titleKey) {
        this.titleKey = titleKey;
    }

    /** Its name in the breadcrumb, a key of T10's account translations. */
    public String titleKey() {
        return titleKey;
    }
}
