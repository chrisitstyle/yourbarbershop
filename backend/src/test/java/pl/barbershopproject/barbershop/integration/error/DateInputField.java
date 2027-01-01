package pl.barbershopproject.barbershop.integration.error;

/** Every date field read from a JSON request body, with the error its operation returns. */
enum DateInputField {

    ORDER_CREATION("POST /orders", "visitDate", """
            {"visitDate":%s,"idOffer":OFFER_ID,"paymentMethod":"GOTOWKA"}""",
            DateInputErrors.STANDARD, """
            [{"fieldName":"order","errorMessage":"Data wizyty jest wymagana"}]"""),

    ORDER_UPDATE("PUT /orders/{idOrder}", "visitDate", """
            {"visitDate":%s,"idOffer":OFFER_ID,"expectedVersion":0}""",
            DateInputErrors.STANDARD, """
            {"visitDate":"Data wizyty jest wymagana"}"""),

    GUEST_ORDER_CREATION("POST /guestorders", "visitDate", """
            {"visitDate":%s,"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700",
             "email":"anna@example.com","idOffer":OFFER_ID,"paymentMethod":"GOTOWKA"}""",
            DateInputErrors.STANDARD, """
            [{"fieldName":"guestOrderCreationDTO","errorMessage":"Data wizyty jest wymagana"}]"""),

    GUEST_ORDER_UPDATE("PUT /guestorders/{idGuestOrder}", "visitDate", """
            {"visitDate":%s,"firstname":"Anna","lastname":"Nowak","phonenumber":"500600700",
             "email":"anna@example.com","idOffer":OFFER_ID,"expectedVersion":0}""",
            DateInputErrors.STANDARD, """
            {"visitDate":"Data wizyty jest wymagana"}"""),

    ADMIN_APPOINTMENT_CREATION("POST /admin/appointments", "start", """
            {"start":%s,"offerId":OFFER_ID,"sendConfirmation":false,
             "customer":{"type":"GUEST","firstName":"Anna","lastName":"Nowak","phone":"500600700"}}""",
            DateInputErrors.APPOINTMENT_PROBLEM, """
            [{"fieldName":"request","errorMessage":"must not be null"}]"""),

    APPOINTMENT_MOVE("POST /admin/appointments/{type}/{id}/reschedule", "newStart", """
            {"newStart":%s,"expectedVersion":0,"sendNotification":false}""",
            DateInputErrors.STANDARD, """
            [{"fieldName":"request","errorMessage":"must not be null"}]"""),

    CALENDAR_SEARCH_FROM("POST /admin/appointments/calendar/search", "from", """
            {"from":%s,"to":"2026-02-10"}""",
            DateInputErrors.CALENDAR_PROBLEM, DateInputErrors.CALENDAR_PROBLEM),

    CALENDAR_SEARCH_TO("POST /admin/appointments/calendar/search", "to", """
            {"to":%s,"from":"2026-02-01"}""",
            DateInputErrors.CALENDAR_PROBLEM, DateInputErrors.CALENDAR_PROBLEM);

    private final String operation;
    private final String fieldName;
    private final String bodyTemplate;
    private final String unreadableValueError;
    private final String missingValueError;

    DateInputField(String operation, String fieldName, String bodyTemplate, String unreadableValueError,
                   String missingValueError) {
        this.operation = operation;
        this.fieldName = fieldName;
        this.bodyTemplate = bodyTemplate;
        this.unreadableValueError = unreadableValueError;
        this.missingValueError = missingValueError;
    }

    /** Documented method and path template. */
    String operation() {
        return operation;
    }

    String path(long orderId, long guestOrderId) {
        return operation.split(" ")[1]
                .replace("{idOrder}", Long.toString(orderId))
                .replace("{idGuestOrder}", Long.toString(guestOrderId))
                .replace("{type}/{id}", "order/" + orderId);
    }

    /** The date is raw JSON, so it can also be an array, a number or null. */
    String body(String dateJson, long offerId) {
        return bodyTemplate.formatted(dateJson).replace("OFFER_ID", Long.toString(offerId));
    }

    String bodyWithoutDate(long offerId) {
        return body("null", offerId).replace("\"" + fieldName + "\":null,", "");
    }

    /** Expected JSON without the timestamp, which only the standard error contains. */
    String unreadableValueError() {
        return unreadableValueError;
    }

    String missingValueError() {
        return missingValueError;
    }

    boolean readsDateOnly() {
        return this == CALENDAR_SEARCH_FROM || this == CALENDAR_SEARCH_TO;
    }
}
