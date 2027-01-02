package pl.barbershopproject.barbershop.validation;

import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;

import java.nio.charset.StandardCharsets;

/**
 * Shared rules for passwords. The minimum length applies only to new passwords. The byte limit of BCrypt also applies
 * to login. Passwords are checked exactly as submitted, without trimming, shortening or normalizing them.
 */
public final class PasswordConstraints {

    /** Minimum number of Unicode code points in a new password. */
    public static final int MIN_PASSWORD_LENGTH = 15;

    /** Maximum number of UTF-8 bytes that BCrypt can hash without ignoring the end of the password. */
    public static final int MAX_PASSWORD_BYTES = 72;

    /** API description of the byte limit. The schema keyword {@code maxLength} counts characters, so it is not used. */
    public static final String PASSWORD_BYTE_LIMIT_DESCRIPTION =
            "Must not exceed " + MAX_PASSWORD_BYTES + " bytes in UTF-8, regardless of the number of characters";

    /** Bean Validation message for every password rejected by {@link NewPassword}. */
    static final String INVALID_NEW_PASSWORD_MESSAGE = "Hasło musi mieć co najmniej " + MIN_PASSWORD_LENGTH
            + " znaków i nie może składać się wyłącznie z białych znaków";

    private PasswordConstraints() {
    }

    /**
     * One character can take up to four bytes, so this limit is independent of the number of characters.
     *
     * @param password submitted password
     * @return true if BCrypt would ignore the end of the password or refuse to hash it
     */
    public static boolean exceedsByteLimit(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }

    /**
     * Call it immediately before hashing, so that earlier business rules keep their precedence.
     *
     * @param newPassword password to be saved
     * @throws PasswordTooLongException if the password exceeds {@value #MAX_PASSWORD_BYTES} bytes in UTF-8
     */
    public static void validateNewPasswordByteLength(String newPassword) {
        if (exceedsByteLimit(newPassword)) {
            throw new PasswordTooLongException();
        }
    }
}
