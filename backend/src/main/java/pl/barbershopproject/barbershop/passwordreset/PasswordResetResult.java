package pl.barbershopproject.barbershop.passwordreset;

/** Outcome of a password reset attempt, reported to the caller after transaction completion. */
public enum PasswordResetResult {

    /** The password was changed and the token consumed. */
    SUCCESS,

    /** The expired token was removed without changing the password. */
    EXPIRED,

    /** No matching token and account remained when checked. */
    INVALID
}
