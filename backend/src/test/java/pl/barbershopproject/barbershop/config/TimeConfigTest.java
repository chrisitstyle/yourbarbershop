package pl.barbershopproject.barbershop.config;

import jakarta.validation.Validation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TimeConfigTest {

    @ParameterizedTest
    @CsvSource({
            "2026-12-15T10:00:00Z, 2026-12-15T11:00",
            "2026-06-15T22:00:00Z, 2026-06-16T00:00",
            "2026-12-15T23:00:00Z, 2026-12-16T00:00",
            "2026-03-29T00:59:59Z, 2026-03-29T01:59:59",
            "2026-03-29T01:00:00Z, 2026-03-29T03:00",
            "2026-10-25T00:30:00Z, 2026-10-25T02:30",
            "2026-10-25T01:30:00Z, 2026-10-25T02:30"
    })
    void onlyVisitsAfterSalonTimeAreValid(Instant instant, LocalDateTime salonTime) {
        var configuration = Validation.byDefaultProvider().configure();
        new TimeConfig().validationClock(Clock.fixed(instant, ZoneOffset.UTC)).customize(configuration);

        try (var factory = configuration.buildValidatorFactory()) {
            var validator = factory.getValidator();
            for (var type : List.of(OrderCreationDTO.class, GuestOrderCreationDTO.class)) {
                assertThat(validator.validateValue(type, "visitDate", salonTime.minusMinutes(30))).hasSize(1);
                assertThat(validator.validateValue(type, "visitDate", salonTime)).hasSize(1);
                assertThat(validator.validateValue(type, "visitDate", salonTime.plusSeconds(1))).isEmpty();
            }
        }
    }
}
