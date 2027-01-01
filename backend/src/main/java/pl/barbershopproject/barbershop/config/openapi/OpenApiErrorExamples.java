package pl.barbershopproject.barbershop.config.openapi;

/** Example bodies of business errors that clients recognize by {@code code}. */
public final class OpenApiErrorExamples {

    public static final String APPOINTMENT_SLOT_TAKEN = """
            {"message":"Termin 2027-08-17T10:00 jest już zajęty","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00","code":"APPOINTMENT_SLOT_TAKEN"}""";
    public static final String APPOINTMENT_STALE = """
            {"message":"APPOINTMENT_STALE","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00","code":"APPOINTMENT_STALE"}""";
    public static final String IDEMPOTENCY_KEY_CONFLICT = """
            {"message":"Idempotency-Key został już użyty dla innych danych żądania","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String ONLINE_PAYMENT_UNAVAILABLE = """
            {"message":"Płatność online jest dostępna dla wizyt rezerwowanych z co najmniej 15-minutowym \
            wyprzedzeniem.","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00",\
            "code":"ONLINE_PAYMENT_UNAVAILABLE"}""";

    private OpenApiErrorExamples() {
    }
}
