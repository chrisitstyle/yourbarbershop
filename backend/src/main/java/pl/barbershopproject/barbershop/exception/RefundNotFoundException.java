package pl.barbershopproject.barbershop.exception;

public class RefundNotFoundException extends RuntimeException {

    public RefundNotFoundException() {
        super("Refund not found");
    }
}
