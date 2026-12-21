package pl.barbershopproject.barbershop.offer.dto;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.math.BigDecimal;

/** Accepts omitted values for legacy requests. Range constraints are field-specific. */
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = FiveMinuteStep.Validator.class)
public @interface FiveMinuteStep {
    String message() default "Czas musi być wielokrotnością 5 minut";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<FiveMinuteStep, BigDecimal> {
        @Override
        public boolean isValid(BigDecimal minutes, ConstraintValidatorContext context) {
            if (minutes == null) {
                return true;
            }
            // Validate before integer conversion so a fractional JSON value cannot be truncated.
            try {
                return minutes.intValueExact() % 5 == 0;
            } catch (ArithmeticException _) {
                return false;
            }
        }
    }
}
