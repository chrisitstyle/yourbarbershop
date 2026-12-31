package pl.barbershopproject.barbershop.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Checks exact monetary scale without rounding or expanding large exponents. */
public final class MonetaryScaleValidator implements ConstraintValidator<ValidMonetaryScale, BigDecimal> {

    private int scale;

    @Override
    public void initialize(ValidMonetaryScale constraint) {
        scale = constraint.scale();
    }

    @Override
    public boolean isValid(BigDecimal amount, ConstraintValidatorContext context) {
        if (amount == null || amount.signum() == 0 || amount.scale() <= scale) {
            return true;
        }

        // A nonzero amount would lose every digit. Avoid constructing an enormous power of ten.
        long digitsToRemove = (long) amount.scale() - scale;
        if (digitsToRemove >= amount.precision()) {
            return false;
        }

        try {
            amount.setScale(scale, RoundingMode.UNNECESSARY);
            return true;
        } catch (ArithmeticException ignored) {
            return false;
        }
    }
}
