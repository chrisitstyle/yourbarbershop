package pl.barbershopproject.barbershop.integration.error;

/** Every date read from a URL parameter, in a request that is valid for 2026-02-05. */
enum DateParameter {

    APPOINTMENT_AVAILABILITY_DATE("/appointments/availability", "date", "offerId=OFFER_ID&", true),
    ADMIN_AVAILABILITY_DATE("/admin/appointments/availability", "date", "", true),
    CALENDAR_FROM("/admin/appointments/calendar", "from", "to=2026-02-06&", true),
    CALENDAR_TO("/admin/appointments/calendar", "to", "from=2026-02-04&", true),
    RESCHEDULING_DATE("/admin/appointments/{type}/{id}/reschedule/availability", "date", "", false),
    RESCHEDULING_FROM("/admin/appointments/{type}/{id}/reschedule/availability", "from", "to=2026-02-06&", false),
    RESCHEDULING_TO("/admin/appointments/{type}/{id}/reschedule/availability", "to", "from=2026-02-04&", false);

    private final String documentedPath;
    private final String parameterName;
    private final String otherParameters;
    private final boolean required;

    DateParameter(String documentedPath, String parameterName, String otherParameters, boolean required) {
        this.documentedPath = documentedPath;
        this.parameterName = parameterName;
        this.otherParameters = otherParameters;
        this.required = required;
    }

    /** @return the operation as named in the API description */
    String operation() {
        return "GET " + documentedPath;
    }

    String parameterName() {
        return parameterName;
    }

    boolean isRequired() {
        return required;
    }

    /** @param encodedDate date as sent in the URL, already percent-encoded */
    String path(String encodedDate, long offerId, long orderId) {
        return pathWithoutDate(offerId, orderId) + parameterName + "=" + encodedDate;
    }

    String pathWithoutDate(long offerId, long orderId) {
        return documentedPath.replace("{type}", "order").replace("{id}", Long.toString(orderId))
                + "?" + otherParameters.replace("OFFER_ID", Long.toString(offerId));
    }
}
