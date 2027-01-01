package pl.barbershopproject.barbershop.integration.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.integration.BaseIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.ADMIN;
import static pl.barbershopproject.barbershop.integration.error.ClientCredential.USER;

/**
 * Requires URL dates to have one format that does not depend on the client's language.
 * The clock shows 2026-01-16 13:00 in Europe/Warsaw.
 */
class DateParameterHttpIntegrationTest extends BaseIntegrationTest {

    private static final String PARAMETER_MESSAGE = "Nieprawidłowa wartość parametru: ";
    private static final String HORIZON_MESSAGE = "Rezerwacja jest możliwa maksymalnie do 31.12.2027.";

    /** An empty value omits the header. The last two request another calendar and other digits. */
    private static final List<String> LANGUAGES = List.of(
            "", "pl-PL", "en-US", "en-GB", "de-DE", "th-TH-u-ca-buddhist-nu-thai", "ar-EG-u-nu-arab");

    private static final List<String> UNREADABLE_DATES = List.of(
            "2026-02-05Z", "2026-02-05z", "2026-02-05+01:00", "2026-02-05-05:00", "2026-02-05+00:00",
            "2026-02-05T00:00", "2026-02-05T10:00:00", "2026-02-05T10:00:00Z", "2026-02-05 10:00",
            "05.02.2026", "5.02.2026", "5.02.26", "05.02.26", "2/5/26", "2/5/2026", "02/05/2026", "05/02/2026",
            "Feb 5, 2026", "5 lut 2026", "٢٠٢٦-٠٢-٠٥", "2569-02-05 BE",
            " 2026-02-05", "2026-02-05 ", "2026 -02-05", "2026-02-05\t",
            "2026", "2026-02", "2026-2-5", "26-02-05", "20260205", "2026-036", "2026-W06-4", "2026/02/05",
            "2026-02-00", "2026-02-29", "2026-02-30", "2026-04-31", "2026-00-10", "2026-13-01", "2100-02-29",
            "0000-02-30", "-0000-01-01", "+0000-01-01", "+2026-02-05", "10000-01-01", "+1000000000-01-01",
            "20489", "today", "null");

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpApiClient client;
    private long offerId;
    private long orderId;

    @BeforeEach
    void bookExistingAppointment() throws Exception {
        client = new HttpApiClient(port, jwtService, userDetailsService);
        offerId = queryForNumber("SELECT MAX(id_offer) FROM offer");
        HttpResponse<String> booking = client.send("POST", "/orders", USER, """
                {"visitDate":"2026-02-04T12:00:00","idOffer":%d,"paymentMethod":"GOTOWKA"}""".formatted(offerId),
                Map.of("Idempotency-Key", "existing-appointment"));
        assertThat(booking.statusCode()).as(booking.body()).isEqualTo(201);
        orderId = queryForNumber("SELECT MAX(id_order) FROM user_order");
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @ParameterizedTest
    @EnumSource
    void documentedDateHasTheSameMeaningInEveryLanguage(DateParameter parameter) throws Exception {
        String path = parameter.path("2026-02-05", offerId, orderId);
        HttpResponse<String> expected = get(path, "");

        assertThat(expected.statusCode()).as(expected.body()).isEqualTo(200);
        for (String language : LANGUAGES) {
            HttpResponse<String> response = get(path, language);

            assertThat(response.statusCode()).as(language).isEqualTo(200);
            assertThat(response.body()).as(language).isEqualTo(expected.body());
        }
    }

    @ParameterizedTest
    @EnumSource
    void anyOtherFormatIsRejectedInEveryLanguage(DateParameter parameter) throws Exception {
        ErrorResponseContract contract = new ErrorResponseContract(client, objectMapper);
        List<String> differences = new ArrayList<>();

        for (String language : List.of("", "pl-PL", "en-US")) {
            for (String date : UNREADABLE_DATES) {
                HttpResponse<String> response = get(parameter.path(encode(date), offerId, orderId), language);
                if (isUnreadableParameterError(parameter.parameterName(), response)) {
                    differences.addAll(contract.differences(parameter.operation(), response));
                } else {
                    differences.add("'%s' in '%s': %d %s".formatted(date, language, response.statusCode(),
                            excerpt(response)));
                }
            }
        }
        assertThat(differences).isEmpty();
    }

    /** An unencoded plus sign arrives as a space, which is also rejected. */
    @ParameterizedTest
    @EnumSource
    void offsetIsRejectedWithAndWithoutAnEncodedPlusSign(DateParameter parameter) throws Exception {
        for (String encodedDate : List.of("2026-02-05%2B01:00", "2026-02-05%2B01%3A00", "2026-02-05+01:00")) {
            HttpResponse<String> response = get(parameter.path(encodedDate, offerId, orderId), "");

            assertThat(isUnreadableParameterError(parameter.parameterName(), response))
                    .as("%s: %s", encodedDate, response.body()).isTrue();
        }
    }

    /** A blank value counts as a missing one. */
    @ParameterizedTest
    @EnumSource
    void missingDateKeepsItsOwnError(DateParameter parameter) throws Exception {
        List<String> paths = List.of(
                parameter.pathWithoutDate(offerId, orderId), parameter.path("", offerId, orderId),
                parameter.path("%20", offerId, orderId), parameter.path("+++", offerId, orderId));

        for (String path : paths) {
            HttpResponse<String> response = get(path, "");

            if (parameter.isRequired()) {
                assertThat(response.statusCode()).as(path).isEqualTo(400);
                assertThat(objectMapper.readTree(response.body()).propertyNames()).as(path)
                        .containsExactlyInAnyOrder("timestamp", "status", "error");
            } else {
                assertRejectedWithMessage("Invalid range", response);
            }
        }
    }

    /** Blank optional dates do not conflict with the one that is given. */
    @ParameterizedTest
    @ValueSource(strings = {"date=2026-02-05", "date=2026-02-05&from=&to=", "date=&from=2026-02-05&to=2026-02-06"})
    void optionalDatesMayBeBlank(String query) throws Exception {
        assertThat(get(reschedulingPath(query), "").statusCode()).isEqualTo(200);
    }

    /** These dates are readable, so the business rules decide about them. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
            APPOINTMENT_AVAILABILITY_DATE | 2026-01-15         | Data wizyty nie może być przeszła
            APPOINTMENT_AVAILABILITY_DATE | 2024-02-29         | Data wizyty nie może być przeszła
            APPOINTMENT_AVAILABILITY_DATE | 0000-02-29         | Data wizyty nie może być przeszła
            APPOINTMENT_AVAILABILITY_DATE | -0001-12-31        | Data wizyty nie może być przeszła
            APPOINTMENT_AVAILABILITY_DATE | -999999999-01-01   | Data wizyty nie może być przeszła
            APPOINTMENT_AVAILABILITY_DATE | 2028-01-01         | HORIZON
            APPOINTMENT_AVAILABILITY_DATE | 2028-02-29         | HORIZON
            APPOINTMENT_AVAILABILITY_DATE | +10000-01-01       | HORIZON
            APPOINTMENT_AVAILABILITY_DATE | +999999999-12-31   | HORIZON
            ADMIN_AVAILABILITY_DATE       | 2026-01-15         | Invalid appointment availability date or offer
            ADMIN_AVAILABILITY_DATE       | 0000-02-29         | Invalid appointment availability date or offer
            ADMIN_AVAILABILITY_DATE       | -999999999-01-01   | Invalid appointment availability date or offer
            ADMIN_AVAILABILITY_DATE       | 2028-02-29         | HORIZON
            ADMIN_AVAILABILITY_DATE       | +10000-01-01       | HORIZON
            CALENDAR_FROM                 | 2024-02-29         | Expected a supported calendar range of 1 to 42 days
            CALENDAR_FROM                 | 2026-02-06         | Invalid range
            CALENDAR_FROM                 | 0000-02-29         | Invalid range
            CALENDAR_FROM                 | -0001-12-31        | Invalid range
            CALENDAR_FROM                 | +10000-01-01       | Invalid range
            CALENDAR_TO                   | 2028-02-29         | Expected a supported calendar range of 1 to 42 days
            CALENDAR_TO                   | 0000-02-29         | Invalid range
            CALENDAR_TO                   | +10000-01-01       | Invalid range
            RESCHEDULING_DATE             | 2028-02-29         | HORIZON
            RESCHEDULING_DATE             | +10000-01-01       | HORIZON
            RESCHEDULING_DATE             | +999999999-12-31   | Invalid range
            RESCHEDULING_DATE             | 0000-02-29         | Invalid range
            RESCHEDULING_DATE             | -999999999-01-01   | Invalid range
            RESCHEDULING_FROM             | 2028-02-29         | HORIZON
            RESCHEDULING_FROM             | 0000-02-29         | Invalid range
            RESCHEDULING_FROM             | 2026-02-06         | Invalid range
            RESCHEDULING_TO               | 2026-02-04         | Invalid range
            RESCHEDULING_TO               | 2028-02-29         | Expected a supported calendar range of 1 to 42 days
            RESCHEDULING_TO               | -0001-12-31        | Invalid range
            """)
    void readableDateStillFollowsTheBusinessRules(DateParameter parameter, String date, String message) throws Exception {
        assertRejectedWithMessage(message.equals("HORIZON") ? HORIZON_MESSAGE : message,
                get(parameter.path(encode(date), offerId, orderId), ""));
    }

    @Test
    void leapDayAndRangeLimitsAreAccepted() throws Exception {
        for (String query : List.of("from=2028-02-29&to=2028-03-01", "from=2024-02-28&to=2024-02-29",
                "from=2026-02-01&to=2026-03-15", "from=1000-01-02&to=1000-01-03", "from=9999-12-30&to=9999-12-31")) {
            assertThat(get("/admin/appointments/calendar?" + query, "").statusCode()).as(query).isEqualTo(200);
        }
        assertThat(get(DateParameter.ADMIN_AVAILABILITY_DATE.path("2027-12-31", offerId, orderId), "").statusCode())
                .isEqualTo(200);
        assertThat(get(DateParameter.ADMIN_AVAILABILITY_DATE.path("2026-01-16", offerId, orderId), "").statusCode())
                .isEqualTo(200);
        assertThat(get(reschedulingPath("from=2027-12-31&to=2028-01-01"), "").statusCode()).isEqualTo(200);
    }

    @Test
    void monthHasOneFormatInEveryLanguage() throws Exception {
        String expected = get(monthPath("2026-02"), "").body();

        for (String language : LANGUAGES) {
            HttpResponse<String> response = get(monthPath("2026-02"), language);
            assertThat(response.statusCode()).as(language).isEqualTo(200);
            assertThat(response.body()).as(language).isEqualTo(expected);

            for (String month : List.of("2026-02Z", "2026-02+01:00", "2026-02-05", "2026-2", "02.2026", "02/2026",
                    "Feb 2026", "202602", " 2026-02", "2026-02 ", "2026-00", "2026-13", "10000-01")) {
                assertThat(isUnreadableParameterError("month", get(monthPath(encode(month)), language)))
                        .as("%s in '%s'", month, language).isTrue();
            }
        }
        assertRejectedWithMessage(HORIZON_MESSAGE, get(monthPath("2028-01"), ""));
        assertRejectedWithMessage("Invalid availability month", get(monthPath("2025-12"), ""));
        assertRejectedWithMessage("Invalid availability month", get(monthPath("0000-02"), ""));
    }

    @Test
    void temporalParametersAreDocumented() throws Exception {
        ErrorResponseContract contract = new ErrorResponseContract(client, objectMapper);

        for (DateParameter parameter : DateParameter.values()) {
            JsonNode documented = documentedParameter(contract, parameter.operation(), parameter.parameterName());
            assertThat(documented.at("/schema/type").asString("")).as("%s", parameter).isEqualTo("string");
            assertThat(documented.at("/schema/format").asString("")).as("%s", parameter).isEqualTo("date");
            assertThat(documented.path("required").asBoolean()).as("%s", parameter).isEqualTo(parameter.isRequired());
        }
        JsonNode month = documentedParameter(contract, "GET /appointments/availability/monthly", "month");
        assertThat(month.at("/schema/type").asString("")).isEqualTo("string");
        assertThat(month.at("/schema/pattern").asString("")).isEqualTo("^[0-9]{4}-(0[1-9]|1[0-2])$");
        assertThat(month.path("description").asString("")).contains("yyyy-MM");
        assertThat(month.path("example").asString("")).matches(month.at("/schema/pattern").asString(""));
    }

    private static JsonNode documentedParameter(ErrorResponseContract contract, String operation, String name) {
        String[] methodAndPath = operation.split(" ");
        return contract.document().path("paths").path(methodAndPath[1])
                .path(methodAndPath[0].toLowerCase(Locale.ROOT)).path("parameters").valueStream()
                .filter(parameter -> parameter.path("name").asString("").equals(name))
                .findFirst().orElseThrow();
    }

    private HttpResponse<String> get(String path, String language) throws IOException, InterruptedException {
        return client.send("GET", path, ADMIN, null, Map.of(HttpHeaders.ACCEPT_LANGUAGE, language));
    }

    private String reschedulingPath(String query) {
        return "/admin/appointments/order/" + orderId + "/reschedule/availability?" + query;
    }

    private String monthPath(String encodedMonth) {
        return "/appointments/availability/monthly?offerId=" + offerId + "&month=" + encodedMonth;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String excerpt(HttpResponse<String> response) {
        return response.body().substring(0, Math.min(120, response.body().length()));
    }

    /** The exact message proves that neither the sent value nor the technical cause is exposed. */
    private boolean isUnreadableParameterError(String parameterName, HttpResponse<String> response) {
        return isErrorWithMessage(PARAMETER_MESSAGE + parameterName, response);
    }

    private boolean isErrorWithMessage(String message, HttpResponse<String> response) {
        boolean json = response.headers().firstValue(HttpHeaders.CONTENT_TYPE).map(MediaType::parseMediaType)
                .filter(MediaType.APPLICATION_JSON::equalsTypeAndSubtype).isPresent();
        if (response.statusCode() != 400 || !json) {
            return false;
        }
        JsonNode error = objectMapper.readTree(response.body());
        return error.propertyNames().size() == 3 && error.has("timestamp")
                && error.path("status").asString("").equals("BAD_REQUEST")
                && error.path("message").asString("").equals(message);
    }

    private void assertRejectedWithMessage(String message, HttpResponse<String> response) {
        assertThat(isErrorWithMessage(message, response))
                .as("%d %s", response.statusCode(), excerpt(response)).isTrue();
    }

    private long queryForNumber(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
