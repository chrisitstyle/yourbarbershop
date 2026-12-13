package pl.barbershopproject.barbershop.payment.dto;

import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.time.Instant;

public record PaymentLinkStatusDTO(Instant holdUntil, Instant serverTime, PaymentStatus paymentStatus,
                                   OrderStatus orderStatus, boolean underReview) {
}
