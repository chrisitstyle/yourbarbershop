package pl.barbershopproject.barbershop.validation;

/** Shared address storage limit, independent of SMTP transport limits in octets. */
public final class EmailAddressConstraints {

    /** Maximum number of Unicode code points in a customer email address. */
    public static final int MAX_EMAIL_LENGTH = 254;

    /** Bean Validation message with the configured code point limit. */
    public static final String EMAIL_TOO_LONG_MESSAGE = "Przekroczono limit {max} znaków dla adresu e-mail";

    private EmailAddressConstraints() {
    }
}
