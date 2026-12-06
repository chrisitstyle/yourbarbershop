package pl.barbershopproject.barbershop.exception;

public class RefundAlreadyExistsException extends RuntimeException {

    public RefundAlreadyExistsException() {
        super("A refund request already exists for this payment");
    }
}
