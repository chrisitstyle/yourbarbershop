package pl.barbershopproject.barbershop.guestorder;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Email;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import pl.barbershopproject.barbershop.admin.AdminAppointmentCustomerType;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCreationRequestDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminAppointmentCustomerRequestDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.payment.PaymentMethod;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.barbershopproject.barbershop.utils.testentities.EmailTestAddresses.email;

/** Checks all three request contracts without Spring, including cascaded customer validation. */
class GuestContactValidationTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final LocalDateTime VISIT = LocalDateTime.of(2099, 1, 5, 10, 0);

    @AfterAll
    static void closeValidatorFactory() {
        FACTORY.close();
    }

    @Test
    void supplementaryCharacterAtLimitFailsOnlyTheExistingEmailFormatRule() {
        String address = "😀" + email(254).substring(1);
        assertThat(VALIDATOR.validate(creation("Guest", address)))
                .extracting(violation -> violation.getConstraintDescriptor().getAnnotation().annotationType().getName())
                .containsExactly(Email.class.getName());
    }

    @ParameterizedTest
    @ValueSource(ints = {45, 46, 199, 200, 201, 253, 254, 255})
    void validatesGuestEmailAcrossBookingChannels(int length) {
        String address = email(length);
        Set<String> violations = length > 254 ? Set.of("email") : Set.of();

        assertThat(invalidFields(creation("Guest", address))).isEqualTo(violations);
        assertThat(invalidFields(edit("Guest", address))).isEqualTo(violations);
        assertThat(invalidFields(adminBooking("Guest", address)))
                .isEqualTo(length > 254 ? Set.of("customer.email") : Set.of());
    }

    @ParameterizedTest
    @ValueSource(ints = {44, 45, 46})
    void validatesNamesAndPhoneIndependentlyOfEmail(int length) {
        String contact = "a".repeat(length);
        String address = email(length);
        boolean accepted = length <= 45;

        assertThat(invalidFields(creation(contact, address))).isEqualTo(accepted
                ? Set.of() : Set.of("firstname", "lastname", "phonenumber"));
        assertThat(invalidFields(edit(contact, address))).isEqualTo(accepted
                ? Set.of() : Set.of("firstname", "lastname", "phonenumber"));
        assertThat(invalidFields(adminBooking(contact, address))).isEqualTo(accepted
                ? Set.of() : Set.of("customer.firstName", "customer.lastName", "customer.phone"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ą", "ł", "😀", "a\u0301"})
    void countsCodePointsWithoutNormalizingOrCountingUtf16Units(String sequence) {
        String prefix = sequence.repeat(44 / sequence.codePointCount(0, sequence.length()));
        String valid = prefix + "😀";
        String tooLong = valid + "a";
        String email = "guest@example.com";

        assertThat(invalidFields(creation(valid, email))).isEmpty();
        assertThat(invalidFields(edit(valid, email))).isEmpty();
        assertThat(invalidFields(adminBooking(valid, email))).isEmpty();

        assertThat(invalidFields(creation(tooLong, email))).containsExactlyInAnyOrder("firstname", "lastname", "phonenumber");
        assertThat(invalidFields(edit(tooLong, email))).containsExactlyInAnyOrder("firstname", "lastname", "phonenumber");
        assertThat(invalidFields(adminBooking(tooLong, email)))
                .containsExactlyInAnyOrder("customer.firstName", "customer.lastName", "customer.phone");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\u2003"})
    void guestNamesAndPhoneRequireText(String blank) {
        assertThat(invalidFields(creation(blank, "guest@example.com")))
                .containsExactlyInAnyOrder("firstname", "lastname", "phonenumber");
        assertThat(invalidFields(edit(blank, null))).containsExactlyInAnyOrder("firstname", "lastname", "phonenumber");
        assertThat(invalidFields(adminBooking(blank, null))).containsExactly("customer.validCustomer");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void onlyPublicBookingRequiresAnEmailInTheRequest(String missing) {
        assertThat(invalidFields(creation("Guest", missing))).containsExactly("email");
        assertThat(invalidFields(edit("Guest", missing))).isEmpty();
        assertThat(invalidFields(adminBooking("Guest", missing))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "invalid", " guest@example.com "})
    void rejectsMalformedEmailBeforeAnyStripping(String email) {
        assertThat(invalidFields(creation("Guest", email))).containsExactly("email");
        assertThat(invalidFields(edit("Guest", email))).containsExactly("email");
        assertThat(invalidFields(adminBooking("Guest", email))).containsExactly("customer.email");
    }

    @Test
    void registeredCustomerRequiresOnlyAnAccountId() {
        assertThat(invalidFields(new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.REGISTERED, 1L, null, null, null, null))).isEmpty();
        assertThat(invalidFields(new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.REGISTERED, 1L, "Guest", null, null, null))).containsExactly("validCustomer");
        assertThat(invalidFields(new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.REGISTERED, null, null, null, null, null))).containsExactly("validCustomer");
    }

    private Set<String> invalidFields(Object request) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        return violations.stream().map(violation -> violation.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    private GuestOrderCreationDTO creation(String contact, String email) {
        return new GuestOrderCreationDTO(contact, contact, contact, email, 1L, VISIT, PaymentMethod.GOTOWKA);
    }

    private GuestOrderUpdateRequestDTO edit(String contact, String email) {
        return new GuestOrderUpdateRequestDTO(contact, contact, contact, email, 1L, VISIT, null, 0L);
    }

    private AdminAppointmentCreationRequestDTO adminBooking(String contact, String email) {
        AdminAppointmentCustomerRequestDTO customer = new AdminAppointmentCustomerRequestDTO(
                AdminAppointmentCustomerType.GUEST, null, contact, contact, contact, email);
        return new AdminAppointmentCreationRequestDTO(1L, VISIT, false, customer);
    }
}
