package pl.barbershopproject.barbershop.offer.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import static pl.barbershopproject.barbershop.offer.validation.OfferConstraints.TIME_STEP_MINUTES;

/** Accepts omitted values for legacy requests. Range constraints are field-specific. */
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = FiveMinuteStepValidator.class)
public @interface FiveMinuteStep {
    String message() default "Czas musi być wielokrotnością " + TIME_STEP_MINUTES + " minut";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
