package pl.barbershopproject.barbershop.user.exception;

public class SelfDeletionException extends RuntimeException {
    public SelfDeletionException(String message) {
        super(message);
    }
}
