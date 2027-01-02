package pl.barbershopproject.barbershop.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.INVALID_NEW_PASSWORD_MESSAGE;
import static pl.barbershopproject.barbershop.validation.PasswordConstraints.MIN_PASSWORD_LENGTH;

/**
 * Requires a password that is not blank and has the minimum number of Unicode code points. Use it only where a
 * password is set, because existing passwords can be shorter. A password that breaks both rules is reported once.
 *
 * <p>The byte limit is checked by {@link PasswordConstraints#validateNewPasswordByteLength(String)}.</p>
 */
@Documented
@Target(FIELD)
@Retention(RUNTIME)
@Constraint(validatedBy = {})
@NotBlank
@CodePointLength(min = MIN_PASSWORD_LENGTH)
@ReportAsSingleViolation
public @interface NewPassword {

    String message() default INVALID_NEW_PASSWORD_MESSAGE;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
