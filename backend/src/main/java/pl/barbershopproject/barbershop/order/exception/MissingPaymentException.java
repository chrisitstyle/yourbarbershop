package pl.barbershopproject.barbershop.order.exception;

import pl.barbershopproject.barbershop.exception.BusinessException;

public class MissingPaymentException extends BusinessException {

    public MissingPaymentException(
            String orderType,
            Long orderId
    ) {
        super(orderType + " o ID " + orderId + " nie ma powiązanej płatności"
        );
    }
}
