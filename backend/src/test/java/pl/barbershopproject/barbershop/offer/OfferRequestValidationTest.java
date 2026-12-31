package pl.barbershopproject.barbershop.offer;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks identical catalogue limits for creation and update before persistence. */
class OfferRequestValidationTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @ParameterizedTest
    @ValueSource(ints = {44, 45, 46})
    void countsCodePointsWithoutNormalizing(int length) {
        String kind = "Ł".repeat(length - 3) + "e\u0301😀";
        assertBothRequests(kind, BigDecimal.TEN, length <= 45);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void requiresNonBlankName(String kind) {
        assertBothRequests(kind, BigDecimal.ONE, false);
    }

    @ParameterizedTest
    @CsvSource({
            ",false", "-1,false", "0,false", "0.001,false", "0.01,true", "0.1,true",
            "999.99,true", "1000.00,false", "12.345,false", "12.340,true", "12.340000,true",
            "1E-2,true", "123400E-4,true", "12345E-3,false", "1E+3,false",
            "1E+2147483647,false", "1E-2147483647,false", "0E-2147483647,false"
    })
    void acceptsOnlyExactPricesInRange(BigDecimal cost, boolean valid) {
        assertBothRequests("Trim", cost, valid);
    }

    private static void assertBothRequests(String kind, BigDecimal cost, boolean valid) {
        OfferCreationRequestDTO creation = new OfferCreationRequestDTO(kind, cost);
        OfferUpdateRequestDTO update = new OfferUpdateRequestDTO(kind, cost);

        assertThat(VALIDATOR.validate(creation).isEmpty()).isEqualTo(valid);
        assertThat(VALIDATOR.validate(update).isEmpty()).isEqualTo(valid);
    }
}
