package pl.barbershopproject.barbershop.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import pl.barbershopproject.barbershop.auth.exception.PasswordTooLongException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordConstraintsTest {

    /** Each text takes 72 bytes in UTF-8, so any additional character exceeds the limit. */
    @ParameterizedTest(name = "case {index}")
    @ValueSource(strings = {
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "ąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąąą",
            "€€€€€€€€€€€€€€€€€€€€€€€€",
            "😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀"})
    void acceptsExactly72BytesAndRejectsOneMore(String password) {
        assertThat(PasswordConstraints.exceedsByteLimit(password.substring(2))).isFalse();
        assertThat(PasswordConstraints.exceedsByteLimit(password)).isFalse();
        assertThat(PasswordConstraints.exceedsByteLimit(password + " ")).isTrue();

        assertThatCode(() -> PasswordConstraints.validateNewPasswordByteLength(password)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordConstraints.validateNewPasswordByteLength(password + " "))
                .isExactlyInstanceOf(PasswordTooLongException.class)
                .hasMessage("Hasło nie może przekraczać 72 bajtów w kodowaniu UTF-8");
    }

    /** Fails if a library update changes the limit, because the constant would then need to change too. */
    @Test
    void limitMatchesTheEncoder() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
        String longestPassword = "a".repeat(PasswordConstraints.MAX_PASSWORD_BYTES);

        assertThat(encoder.matches(longestPassword, encoder.encode(longestPassword))).isTrue();
        assertThatIllegalArgumentException().isThrownBy(() -> encoder.encode(longestPassword + "a"));
    }
}
