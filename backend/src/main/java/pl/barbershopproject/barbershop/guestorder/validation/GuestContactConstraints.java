package pl.barbershopproject.barbershop.guestorder.validation;

/** Storage limits shared by guest booking requests and the guest order mapping. */
public final class GuestContactConstraints {

    /** Maximum Unicode code points in the guest's first name. */
    public static final int MAX_FIRST_NAME_LENGTH = 45;

    /** Maximum Unicode code points in the guest's last name. */
    public static final int MAX_LAST_NAME_LENGTH = 45;

    /** Maximum Unicode code points in the guest's phone number. */
    public static final int MAX_PHONE_NUMBER_LENGTH = 45;

    private GuestContactConstraints() {
    }
}
