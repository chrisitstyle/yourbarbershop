package pl.barbershopproject.barbershop.payment;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Available payment methods for reservations")
public enum PaymentMethod {

    @Schema(description = "Cash payment on site at the barbershop")
    GOTOWKA(null),

    @Schema(description = "Online card payment handled via Stripe Checkout")
    KARTA_ONLINE("card"),

    @Schema(description = "Card payment on site at the payment terminal")
    KARTA_NA_MIEJSCU(null),

    @Schema(description = "BLIK payment in PLN handled via Stripe Checkout")
    BLIK_ONLINE("blik");

    private final String stripeType;

    PaymentMethod(String stripeType) {
        this.stripeType = stripeType;
    }

    public String stripeCheckoutType() {
        if (!isOnlinePayment()) {
            throw new IllegalArgumentException("Stripe Checkout requires an online payment");
        }
        return stripeType;
    }

    public boolean isOnlinePayment() {
        return stripeType != null;
    }
}

