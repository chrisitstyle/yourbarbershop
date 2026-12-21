package pl.barbershopproject.barbershop.offer;

import jakarta.validation.Validation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationDTO;
import pl.barbershopproject.barbershop.offer.dto.UpdateOfferDTO;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class OfferTimeValidationTest {
    @ParameterizedTest
    @CsvSource({"5,0,true", "180,30,true", "0,0,false", "185,0,false", "6,0,false",
            "30,-5,false", "30,35,false", "30,7,false", "30.5,0,false", "5,0.7,false", ",,true"})
    void validatesBothPayloads(BigDecimal duration, BigDecimal buffer, boolean valid) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var create = new OfferCreationDTO("Trim", BigDecimal.TEN, duration, buffer);
            var update = new UpdateOfferDTO("Trim", BigDecimal.TEN, duration, buffer);
            assertThat(validator.validate(create).isEmpty()).isEqualTo(valid);
            assertThat(validator.validate(update).isEmpty()).isEqualTo(valid);
        }
    }
}
