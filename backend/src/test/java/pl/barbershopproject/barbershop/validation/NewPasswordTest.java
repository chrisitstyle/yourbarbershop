package pl.barbershopproject.barbershop.validation;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.auth.RegisterRequest;
import pl.barbershopproject.barbershop.auth.ResetPasswordRequest;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.utils.testentities.AuthTestEntities.createResetPasswordRequest;

/** Requires exactly one error for an invalid password in each request that sets one. */
class NewPasswordTest {

    private static final String INVALID_NEW_PASSWORD =
            "Hasło musi mieć co najmniej 15 znaków i nie może składać się wyłącznie z białych znaków";
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeValidatorFactory() {
        FACTORY.close();
    }

    @ParameterizedTest(name = "case {index}")
    @NullAndEmptySource
    @ValueSource(strings = {
            " ", "               ", "\t\n\t\n\t\n\t\n\t\n\t\n\t\n\t\n",
            "abcdefghijklmn", "ąćęłńóśźżąćęłń", "😀😀😀😀😀😀😀😀😀😀😀😀😀😀"})
    void blankOrShorterPasswordHasOneError(@Nullable String password) {
        for (Object request : requestsWith(password)) {
            assertThat(newPasswordErrors(request)).containsExactly(INVALID_NEW_PASSWORD);
        }
    }

    /** No character classes are required. Spaces count as characters. */
    @ParameterizedTest(name = "case {index}")
    @ValueSource(strings = {
            "abcdefghijklmno", "abcdefghijklmnop", "111111111111111", "ąćęłńóśźżąćęłńó", "  a           b  ",
            "😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀"})
    void passwordOfAtLeast15CodePointsIsValid(String password) {
        for (Object request : requestsWith(password)) {
            assertThat(newPasswordErrors(request)).isEmpty();
        }
    }

    private static List<Object> requestsWith(@Nullable String password) {
        return List.of(
                new RegisterRequest("Anna", "Nowak", "anna@example.com", password, "captcha"),
                new UserCreationDTO("Anna", "Nowak", "anna@example.com", password, "USER"),
                createResetPasswordRequest("token", password, "confirmation"));
    }

    private static List<String> newPasswordErrors(Object request) {
        String field = request instanceof ResetPasswordRequest ? "newPassword" : "password";
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        assertThat(violations.stream().map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toSet())).isSubsetOf(field);
        return violations.stream().map(ConstraintViolation::getMessage).toList();
    }
}
