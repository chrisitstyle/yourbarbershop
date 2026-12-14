package pl.barbershopproject.barbershop.exception;

/**
 * An unchecked business failure with a client-facing message. Grouped MVC handlers
 * accept this type so that Spring skips technical wrappers when resolving a cause.
 * Each handler still explicitly lists the exceptions it maps.
 */
public abstract class BusinessException extends RuntimeException {

    protected BusinessException(String message) {
        super(message);
    }

    protected BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
