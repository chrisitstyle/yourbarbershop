package pl.barbershopproject.barbershop.integration.error;

/** Expected errors shared by several {@link DateInputField} constants. */
final class DateInputErrors {

    /** Error without its timestamp. */
    static final String STANDARD = """
            {"status":400,"error":"Bad Request"}""";
    static final String APPOINTMENT_PROBLEM = """
            {"detail":"Invalid administrator appointment request","instance":"/admin/appointments",
             "status":400,"title":"Bad Request"}""";
    static final String CALENDAR_PROBLEM = """
            {"detail":"Invalid calendar search request","instance":"/admin/appointments/calendar/search",
             "status":400,"title":"Bad Request"}""";

    private DateInputErrors() {
    }
}
