package pl.barbershopproject.barbershop.offer;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class OfferTimeValidationTest {
    @ParameterizedTest
    @CsvSource({"5,0,true", "180,30,true", "0,0,false", "185,0,false", "6,0,false",
            "30,-5,false", "30,35,false", "30,7,false", "30.5,0,false", "5,0.7,false", ",,true"})
    void validatesBothPayloads(BigDecimal duration, BigDecimal buffer, boolean valid) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            OfferCreationRequestDTO create = new OfferCreationRequestDTO("Trim", BigDecimal.TEN, duration, buffer);
            OfferUpdateRequestDTO update = new OfferUpdateRequestDTO("Trim", BigDecimal.TEN, duration, buffer);
            assertThat(validator.validate(create).isEmpty()).isEqualTo(valid);
            assertThat(validator.validate(update).isEmpty()).isEqualTo(valid);
        }
    }
}
