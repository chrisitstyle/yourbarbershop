package pl.barbershopproject.barbershop.user;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import pl.barbershopproject.barbershop.user.exception.EmailAlreadyExistsException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Requires both the MySQL duplicate code and the exact Hibernate constraint name. */
class UserEmailConflictTranslatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"idx_user_email", "user.idx_user_email"})
    void translatesOnlyTheEmailIndex(String constraintName) {
        DataIntegrityViolationException failure = integrityFailure(1062, constraintName);

        assertThatThrownBy(() -> saveWithFailure(failure))
                .isInstanceOf(EmailAlreadyExistsException.class)
                .hasMessage("Email already taken");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"PRIMARY", "other.idx_user_email", "user.idx_user_email_backup",
            "prefix_idx_user_email", "idx_token", "user.idx_user_email.extra"})
    void rejectsFalseMatchesEvenWhenTheMessageMentionsTheIndex(String constraintName) {
        DataIntegrityViolationException failure = integrityFailure(1062, constraintName);

        assertThatThrownBy(() -> saveWithFailure(failure)).isSameAs(failure);
    }

    @Test
    void preservesOtherSqlErrorsOnTheSameIndex() {
        DataIntegrityViolationException failure = integrityFailure(1452, "user.idx_user_email");

        assertThatThrownBy(() -> saveWithFailure(failure)).isSameAs(failure);
    }

    @Test
    void preservesDuplicateKeyWithoutConstraintMetadata() {
        DuplicateKeyException failure = new DuplicateKeyException("idx_user_email");

        assertThatThrownBy(() -> saveWithFailure(failure)).isSameAs(failure);
    }

    private DataIntegrityViolationException integrityFailure(int errorCode, String constraintName) {
        SQLException sqlFailure = new SQLException("Duplicate entry 'idx_user_email' for key 'PRIMARY'", "23000", errorCode);
        ConstraintViolationException violation = new ConstraintViolationException(
                "Constraint violation", sqlFailure, constraintName
        );
        return new DataIntegrityViolationException("Write failed", violation);
    }

    private void saveWithFailure(DataIntegrityViolationException failure) {
        UserEmailConflictTranslator.executeWithEmailConflictTranslation(() -> {
            throw failure;
        }, "Email already taken");
    }
}
