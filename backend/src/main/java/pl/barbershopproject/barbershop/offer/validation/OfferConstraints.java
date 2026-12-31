package pl.barbershopproject.barbershop.offer.validation;

/** Limits for current catalogue entries, independent of historical booking snapshots. */
public final class OfferConstraints {

    public static final int MAX_KIND_LENGTH = 45;

    public static final int COST_PRECISION = 5;
    public static final int COST_SCALE = 2;
    public static final String MIN_COST = "0.01";
    public static final String MAX_COST = "999.99";

    public static final int TIME_STEP_MINUTES = 5;
    public static final int MIN_DURATION_MINUTES = TIME_STEP_MINUTES;
    public static final int MAX_DURATION_MINUTES = 180;
    public static final int DEFAULT_DURATION_MINUTES = 30;

    public static final int MIN_BUFFER_MINUTES = 0;
    public static final int MAX_BUFFER_MINUTES = 30;
    public static final int DEFAULT_BUFFER_MINUTES = 0;

    private OfferConstraints() {
    }
}
