package pl.barbershopproject.barbershop.user;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;

import java.util.function.Supplier;

/** Translates only MySQL duplicate entries for the user email index. */
public final class UserEmailConflictTranslator {

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String EMAIL_INDEX = "idx_user_email";
    private static final String QUALIFIED_EMAIL_INDEX = "user." + EMAIL_INDEX;

    private UserEmailConflictTranslator() {
    }

    /**
     * Executes a write that materializes the email constraint before returning.
     *
     * @param write user insert or update, including any required flush
     * @param conflictMessage public message for the calling operation
     * @return the saved account
     * @throws EmailAlreadyExistsException if another account owns the email
     * @throws DataIntegrityViolationException for unrelated integrity failures
     */
    public static User executeWithEmailConflictTranslation(Supplier<User> write, String conflictMessage) {
        try {
            return write.get();
        } catch (DataIntegrityViolationException failure) {
            if (failure.getCause() instanceof ConstraintViolationException violation
                    && violation.getErrorCode() == MYSQL_DUPLICATE_ENTRY
                    && isEmailIndex(violation.getConstraintName())) {
                throw new EmailAlreadyExistsException(conflictMessage);
            }
            throw failure;
        }
    }

    private static boolean isEmailIndex(String constraintName) {
        return EMAIL_INDEX.equals(constraintName) || QUALIFIED_EMAIL_INDEX.equals(constraintName);
    }
}
