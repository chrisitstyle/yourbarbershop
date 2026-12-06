package pl.barbershopproject.barbershop.auth.exception;

public class InvalidEmailLoginCodeException extends RuntimeException {
    public InvalidEmailLoginCodeException(String message) {
        super(message);
    }
}
