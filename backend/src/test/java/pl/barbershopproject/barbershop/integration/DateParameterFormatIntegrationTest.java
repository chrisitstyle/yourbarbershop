package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.MethodParameter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.config.TimeConfig.ISO_LOCAL_DATE_PATTERN;

/** Requires every controller to read dates in the project format, so that no date depends on the client's language. */
class DateParameterFormatIntegrationTest extends BaseIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    /** Includes parameters without {@code @RequestParam}, because Spring MVC also reads those from the URL. */
    @Test
    void everyDateParameterDeclaresTheProjectFormat() {
        List<MethodParameter> dateParameters = handlerMapping.getHandlerMethods().values().stream()
                .flatMap(handlerMethod -> Arrays.stream(handlerMethod.getMethodParameters()))
                .filter(parameter -> parameter.nestedIfOptional().getNestedParameterType() == LocalDate.class)
                .toList();

        assertThat(dateParameters).isNotEmpty();
        assertThat(dateParameters).filteredOn(parameter -> !hasProjectFormat(parameter))
                .extracting(parameter -> parameter.getContainingClass().getSimpleName() + ": " + parameter)
                .as("LocalDate parameters without @DateTimeFormat(pattern = ISO_LOCAL_DATE_PATTERN)").isEmpty();
    }

    /** Fallback patterns are rejected too, because they would allow other formats. */
    private static boolean hasProjectFormat(MethodParameter parameter) {
        DateTimeFormat format = parameter.getParameterAnnotation(DateTimeFormat.class);
        return format != null && format.pattern().equals(ISO_LOCAL_DATE_PATTERN) && format.fallbackPatterns().length == 0;
    }
}
