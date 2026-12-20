package pl.barbershopproject.barbershop.admin.dto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.barbershopproject.barbershop.order.AdminCancellationResult.ReservationType;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository.RefundHistoryRow;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminRefundHistoryItemDTOTest {

    @Test
    void shouldPreserveGuestLateCaptureAndNullableCompletionTime() {
        RefundHistoryRow row = mock(RefundHistoryRow.class);
        Instant requestedAt = Instant.parse("2026-11-04T12:30:00Z");
        when(row.getRefundId()).thenReturn(11L);
        when(row.getPaymentId()).thenReturn(12L);
        when(row.getOrderId()).thenReturn(null);
        when(row.getGuestOrderId()).thenReturn(13L);
        when(row.getAmount()).thenReturn(new BigDecimal("45.50"));
        when(row.getCurrency()).thenReturn("PLN");
        when(row.getStatus()).thenReturn(RefundStatus.PENDING);
        when(row.getRequestedAt()).thenReturn(requestedAt);
        when(row.getLateCaptureIncidentId()).thenReturn(14L);

        assertThat(AdminRefundHistoryItemDTO.fromHistoryRow(row)).isEqualTo(
                new AdminRefundHistoryItemDTO(11L, 12L, 13L, ReservationType.GUEST,
                        new BigDecimal("45.50"), "PLN", RefundStatus.PENDING, requestedAt, null, 14L));
    }

    @ParameterizedTest
    @CsvSource({",", "7,7", "7,8"})
    void shouldRequireExactlyOneReservation(Long orderId, Long guestOrderId) {
        RefundHistoryRow row = mock(RefundHistoryRow.class);
        when(row.getOrderId()).thenReturn(orderId);
        when(row.getGuestOrderId()).thenReturn(guestOrderId);

        assertThatIllegalStateException()
                .isThrownBy(() -> AdminRefundHistoryItemDTO.fromHistoryRow(row))
                .withMessage("Refund payment must belong to exactly one reservation");
    }
}
