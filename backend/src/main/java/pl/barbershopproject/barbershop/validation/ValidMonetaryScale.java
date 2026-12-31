package pl.barbershopproject.barbershop.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/** Requires an amount exactly representable at the specified scale. Null and trailing zeros are allowed. */
@Documented
@Target({FIELD, METHOD, PARAMETER, ANNOTATION_TYPE, TYPE_USE})
@Retention(RUNTIME)
@Constraint(validatedBy = MonetaryScaleValidator.class)
public @interface ValidMonetaryScale {

    /** Number of fractional digits available in the currency's minor unit. */
    int scale();

    String message() default "Kwota wymaga zaokrąglenia do {scale} miejsc po przecinku";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
