package pl.barbershopproject.barbershop.offer.dto;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.math.BigDecimal;

import static pl.barbershopproject.barbershop.offer.validation.OfferConstraints.TIME_STEP_MINUTES;

/** Rejects fractional minutes before conversion to the catalogue's integer fields. */
public final class FiveMinuteStepValidator implements ConstraintValidator<FiveMinuteStep, BigDecimal> {

    @Override
    public boolean isValid(BigDecimal minutes, ConstraintValidatorContext context) {
        if (minutes == null) {
            return true;
        }

        try {
            return minutes.intValueExact() % TIME_STEP_MINUTES == 0;
        } catch (ArithmeticException ignored) {
            return false;
        }
    }
}
