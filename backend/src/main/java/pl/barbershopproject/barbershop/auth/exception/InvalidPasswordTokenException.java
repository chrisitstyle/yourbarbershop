package pl.barbershopproject.barbershop.auth.exception;

public class InvalidPasswordTokenException extends RuntimeException {
    public InvalidPasswordTokenException(String message) {
        super(message);
    }
}
