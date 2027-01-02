package pl.barbershopproject.barbershop.config.openapi;

/** Example error bodies used in the API description. The messages are the ones sent by the application. */
public final class OpenApiErrorExamples {

    // Bodies created by Spring Boot, without an error message.
    public static final String STANDARD_BAD_REQUEST = """
            {"timestamp":"2027-08-10T10:00:00.125Z","status":400,"error":"Bad Request"}""";
    public static final String STANDARD_UNAUTHORIZED = """
            {"timestamp":"2027-08-10T10:00:00.125Z","status":401,"error":"Unauthorized"}""";
    public static final String STANDARD_NOT_FOUND = """
            {"timestamp":"2027-08-10T10:00:00.125Z","status":404,"error":"Not Found"}""";
    public static final String STANDARD_CONFLICT = """
            {"timestamp":"2027-08-10T10:00:00.125Z","status":409,"error":"Conflict"}""";
    public static final String STANDARD_SERVER_ERROR = """
            {"timestamp":"2027-08-10T10:00:00.125Z","status":500,"error":"Internal Server Error"}""";

    // Errors that clients recognize by code.
    public static final String APPOINTMENT_SLOT_TAKEN = """
            {"message":"Termin 2027-08-17T10:00 jest już zajęty","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00","code":"APPOINTMENT_SLOT_TAKEN"}""";
    public static final String APPOINTMENT_STALE = """
            {"message":"APPOINTMENT_STALE","status":"CONFLICT","timestamp":"2027-08-10T12:00:00",\
            "code":"APPOINTMENT_STALE"}""";
    public static final String APPOINTMENT_NOT_FUTURE_OR_PLANNED = """
            {"message":"APPOINTMENT_NOT_FUTURE_OR_PLANNED","status":"CONFLICT","timestamp":"2027-08-10T12:00:00",\
            "code":"APPOINTMENT_NOT_FUTURE_OR_PLANNED"}""";
    public static final String PAYMENT_NOT_ELIGIBLE = """
            {"message":"PAYMENT_NOT_ELIGIBLE","status":"CONFLICT","timestamp":"2027-08-10T12:00:00",\
            "code":"PAYMENT_NOT_ELIGIBLE"}""";
    public static final String ONLINE_PAYMENT_UNAVAILABLE = """
            {"message":"Płatność online jest dostępna dla wizyt rezerwowanych z co najmniej 15-minutowym \
            wyprzedzeniem.","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00",\
            "code":"ONLINE_PAYMENT_UNAVAILABLE"}""";

    // Invalid request fields and parameters.
    public static final String MISSING_EMAIL = """
            {"email":"Email jest wymagany"}""";
    public static final String MISSING_VISIT_DATE = """
            {"visitDate":"Data wizyty jest wymagana"}""";
    public static final String INVALID_OFFER_FIELDS = """
            {"kind":"Rodzaj jest wymagany","cost":"Cena musi być wyrażona w pełnych groszach"}""";
    public static final String TOO_SHORT_NEW_PASSWORD = """
            {"newPassword":"Hasło musi mieć co najmniej 15 znaków i nie może składać się wyłącznie z białych znaków"}""";
    public static final String INVALID_EMAIL_RECIPIENT = """
            {"to":"Podaj jeden prawidłowy adres e-mail"}""";
    public static final String INVALID_CHECKOUT_SESSION_ID = """
            {"sessionId":"must match \\"cs_[a-zA-Z0-9_]{1,250}\\""}""";
    public static final String MISSING_SUPPORT_CASE = """
            {"stripeSupportCase":"must not be blank"}""";
    public static final String INVALID_IDEMPOTENCY_KEY = """
            [{"fieldName":"Idempotency-Key","errorMessage":"Idempotency-Key nie może przekraczać 255 znaków"}]""";
    public static final String INVALID_OFFER_ID = """
            [{"fieldName":"offerId","errorMessage":"must be greater than 0"}]""";
    public static final String INVALID_APPOINTMENT_ID = """
            [{"fieldName":"id","errorMessage":"must be greater than 0"}]""";
    public static final String INVALID_INCIDENT_PAGE = """
            [{"fieldName":"page","errorMessage":"must be greater than or equal to 0"}]""";
    public static final String INVALID_INCIDENT_PAYMENT_ID = """
            [{"fieldName":"id","errorMessage":"must be greater than or equal to 1"}]""";

    // Parameter values that cannot be converted. Each message names a parameter of the documented operation.
    private static final String UNREADABLE_PARAMETER_START = "{\"message\":\"Nieprawidłowa wartość parametru: ";
    private static final String UNREADABLE_PARAMETER_END = """
            ","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String UNREADABLE_ID = UNREADABLE_PARAMETER_START + "id" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_ORDER_ID = UNREADABLE_PARAMETER_START + "idOrder" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_GUEST_ORDER_ID =
            UNREADABLE_PARAMETER_START + "idGuestOrder" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_OFFER_ID = UNREADABLE_PARAMETER_START + "idOffer" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_USER_ID = UNREADABLE_PARAMETER_START + "idUser" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_REFUND_ID =
            UNREADABLE_PARAMETER_START + "refundId" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_INCIDENT_ID =
            UNREADABLE_PARAMETER_START + "incidentId" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_RESERVATION_ID =
            UNREADABLE_PARAMETER_START + "reservationId" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_ORDER_STATUS =
            UNREADABLE_PARAMETER_START + "orderStatus" + UNREADABLE_PARAMETER_END;
    public static final String UNREADABLE_EXPECTED_VERSION =
            UNREADABLE_PARAMETER_START + "expectedVersion" + UNREADABLE_PARAMETER_END;

    // Rejected values.
    public static final String UNKNOWN_ROLE = """
            {"message":"Dostępne role: [USER, ADMIN]","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String UNKNOWN_ORDER_STATUS = """
            {"message":"Dostępne statusy zamówienia: [NOWE, ZREALIZOWANE, ANULOWANE]","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String BEYOND_BOOKING_HORIZON = """
            {"message":"Rezerwacja jest możliwa maksymalnie do 31.12.2028.","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String UNAVAILABLE_START = """
            {"message":"Wybierz przyszły termin zgodny z siatką godzin pracy salonu","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String UNCHANGED_START = """
            {"message":"Unchanged appointment time","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String REMOVED_GUEST_EMAIL = """
            {"message":"The existing guest email cannot be removed","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String PAST_AVAILABILITY_DATE = """
            {"message":"Data wizyty nie może być przeszła","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String PAST_AVAILABILITY_MONTH = """
            {"message":"Invalid availability month","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String PAST_DATE_OR_MISSING_OFFER = """
            {"message":"Invalid appointment availability date or offer","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_RESCHEDULING_RANGE = """
            {"message":"Invalid range","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String CALENDAR_RANGE_TOO_LONG = """
            {"message":"Expected a supported calendar range of 1 to 42 days","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_CALENDAR_FILTERS = """
            {"message":"Invalid calendar filters","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String CUSTOMER_SEARCH_TOO_SHORT = """
            {"message":"Invalid customer search","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_REFUND_PAGE = """
            {"message":"Numer strony nie może być ujemny","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String UNEXPECTED_CHECKOUT_SESSION = """
            {"message":"Unexpected Stripe Checkout Session","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String REJECTED_CAPTCHA = """
            {"message":"Weryfikacja CAPTCHA nie powiodła się.","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_RESET_TOKEN = """
            {"message":"Invalid token","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String PASSWORD_TOO_LONG = """
            {"message":"Hasło nie może przekraczać 72 bajtów w kodowaniu UTF-8","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String BLOCKED_RECIPIENT = """
            {"message":"Nie można wysłać wiadomości na ten adres e-mail.","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_PAYMENT_LINK = """
            {"message":"Nieprawidłowy link do płatności","status":"BAD_REQUEST","timestamp":"2027-08-10T12:00:00"}""";
    public static final String INVALID_WEBHOOK_SIGNATURE = """
            {"message":"Niepoprawny podpis webhooka Stripe","status":"BAD_REQUEST",\
            "timestamp":"2027-08-10T12:00:00"}""";

    // Failed sign-in and denied access.
    public static final String INVALID_CREDENTIALS = "Nieprawidłowy email lub hasło";
    public static final String INVALID_LOGIN_CODE = """
            {"message":"Invalid or expired login code","status":"UNAUTHORIZED","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_REFRESH_TOKEN = """
            {"message":"Missing refresh token","status":"UNAUTHORIZED","timestamp":"2027-08-10T12:00:00"}""";
    public static final String FOREIGN_ACCOUNT = """
            {"message":"You are not allowed to access this user","status":"FORBIDDEN",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String OWN_ACCOUNT_DELETION = """
            {"message":"Nie można usunąć własnego konta","status":"FORBIDDEN","timestamp":"2027-08-10T12:00:00"}""";
    public static final String REQUEST_LIMIT_EXCEEDED =
            "Przekroczono limit zapytań. Spróbuj ponownie za około 15 minut.";

    // Missing resources.
    public static final String MISSING_USER = """
            {"message":"Użytkownik o podanym ID nie istnieje","status":"NOT_FOUND",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_CUSTOMER = """
            {"message":"Customer not found","status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_ORDER = """
            {"message":"Zamówienie o ID: 10 nie istnieje","status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_GUEST_ORDER = """
            {"message":"Nie znaleziono zamówienia gościa o ID: 42","status":"NOT_FOUND",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_OFFER = """
            {"message":"Oferta o ID: 3 nie istnieje","status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_APPOINTMENT = """
            {"message":"Appointment not found","status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_PAYMENT = """
            {"message":"Nie znaleziono płatności o ID: 47","status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";
    public static final String MISSING_RESOURCE = """
            {"message":null,"status":"NOT_FOUND","timestamp":"2027-08-10T12:00:00"}""";

    // Conflicts and failures of external services.
    public static final String IDEMPOTENCY_KEY_CONFLICT = """
            {"message":"Idempotency-Key został już użyty dla innych danych żądania","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String USER_WITH_ORDERS = """
            {"message":"Nie można usunąć użytkownika z historią zamówień","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String PAID_ORDER_DELETION = """
            {"message":"Można usunąć tylko nieopłacone rezerwacje z płatnością na miejscu","status":"CONFLICT",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String PAYMENT_ALREADY_COMPLETED = """
            {"message":"Płatność została już opłacona","status":"CONFLICT","timestamp":"2027-08-10T12:00:00"}""";
    public static final String EMAIL_ALREADY_REGISTERED = """
            {"message":"Użytkownik o podanym adresie e-mail już istnieje","status":"UNPROCESSABLE_CONTENT",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String EMAIL_NOT_CONFIRMED = """
            {"message":"Nie udało się wysłać wiadomości e-mail.","status":"BAD_GATEWAY",\
            "timestamp":"2027-08-10T12:00:00"}""";
    public static final String REFUND_NOT_CONFIRMED = """
            {"message":"Refund outcome requires verification with Stripe","status":"BAD_GATEWAY",\
            "timestamp":"2027-08-10T12:00:00"}""";

    // Problem details.
    public static final String MISSING_ORDER_PROBLEM = """
            {"detail":"Zamówienie o ID: 18 nie istnieje","instance":"/admin/orders/18/cancel","status":404,\
            "title":"Not Found"}""";
    public static final String MISSING_GUEST_ORDER_PROBLEM = """
            {"detail":"Nie znaleziono zamówienia gościa o ID: 42","instance":"/admin/guest-orders/42/cancel",\
            "status":404,"title":"Not Found"}""";
    public static final String MISSING_REFUND_PROBLEM = """
            {"detail":"Zwrot o ID: 9 nie istnieje","instance":"/admin/refunds/9","status":404,"title":"Not Found"}""";
    public static final String MISSING_LATE_PAYMENT_PROBLEM = """
            {"detail":"Late payment incident not found","instance":"/admin/payment-incidents/late-payments/12",\
            "status":404,"title":"Not Found"}""";
    public static final String MISSING_REFUNDED_LATE_PAYMENT_PROBLEM = """
            {"detail":"Late payment incident not found",\
            "instance":"/admin/payment-incidents/late-payments/12/refund","status":404,"title":"Not Found"}""";
    public static final String INACTIVE_ORDER_PROBLEM = """
            {"detail":"Można anulować tylko aktywną rezerwację","instance":"/admin/orders/18/cancel","status":409,\
            "title":"Conflict"}""";
    public static final String INACTIVE_GUEST_ORDER_PROBLEM = """
            {"detail":"Można anulować tylko aktywną rezerwację","instance":"/admin/guest-orders/42/cancel",\
            "status":409,"title":"Conflict"}""";
    public static final String UNSUPPORTED_RESERVATION_TYPE_PROBLEM = """
            {"detail":"Expected ORDER or GUEST_ORDER","instance":"/admin/payment-incidents/late-payments",\
            "status":400,"title":"Bad Request"}""";
    public static final String INVALID_LATE_PAYMENT_ID_PROBLEM = """
            {"detail":"Validation failure","instance":"/admin/payment-incidents/late-payments/0","status":400,\
            "title":"Bad Request"}""";
    public static final String UNEXPECTED_REFUND_PARAMETERS_PROBLEM = """
            {"detail":"Unexpected refund parameters","instance":"/admin/payment-incidents/late-payments/12/refund",\
            "status":400,"title":"Bad Request"}""";
    public static final String LATE_PAYMENT_MISMATCH_PROBLEM = """
            {"detail":"CAPTURE_OR_RESERVATION_MISMATCH",\
            "instance":"/admin/payment-incidents/late-payments/12/refund","status":409,"title":"Conflict"}""";
    public static final String LATE_PAYMENT_NOT_VERIFIED_PROBLEM = """
            {"detail":"STRIPE_VERIFICATION_UNAVAILABLE",\
            "instance":"/admin/payment-incidents/late-payments/12/refund","status":502,"title":"Bad Gateway"}""";
    public static final String INVALID_CALENDAR_SEARCH_PROBLEM = """
            {"detail":"Invalid calendar search request","instance":"/admin/appointments/calendar/search",\
            "status":400,"title":"Bad Request"}""";
    public static final String INVALID_APPOINTMENT_REQUEST_PROBLEM = """
            {"detail":"Invalid administrator appointment request","instance":"/admin/appointments","status":400,\
            "title":"Bad Request"}""";
    public static final String INVALID_CUSTOMER_SEARCH_PROBLEM = """
            {"detail":"Invalid administrator appointment request",\
            "instance":"/admin/appointments/customers/search","status":400,"title":"Bad Request"}""";
    public static final String UNKNOWN_CHECKOUT_SESSION_PROBLEM = """
            {"detail":"Checkout session was not found in Stripe",\
            "instance":"/admin/checkout-incidents/47/verify-session","status":400,"title":"Bad Request"}""";
    public static final String CHECKOUT_NOT_VERIFIED_PROBLEM = """
            {"detail":"Stripe session verification unavailable",\
            "instance":"/admin/checkout-incidents/47/verify-session","status":502,"title":"Bad Gateway"}""";

    private OpenApiErrorExamples() {
    }
}
