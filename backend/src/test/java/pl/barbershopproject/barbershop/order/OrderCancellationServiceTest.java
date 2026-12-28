package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.guestorder.GuestOrderService;
import pl.barbershopproject.barbershop.payment.refund.RefundResult;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.RefundTransactionService;
import pl.barbershopproject.barbershop.payment.refund.StripeRefundService;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundAlreadySubmittedException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundReconciliationRequiredException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderCancellationServiceTest {

    @Mock
    private OrderService orderService;
    @Mock
    private GuestOrderService guestOrderService;
    @Mock
    private StripeRefundService stripeRefundService;
    @Mock
    private RefundTransactionService refundTransactionService;
    @InjectMocks
    private OrderCancellationService orderCancellationService;

    @ParameterizedTest
    @EnumSource(value = RefundStatus.class, names = {
            "RECONCILIATION_REQUIRED", "PENDING", "SUCCEEDED", "FAILED", "CANCELED"
    })
    void shouldReturnPersistedRefundAfterSubmissionRequiresReconciliation(RefundStatus persistedStatus) {
        when(guestOrderService.prepareAdminCancellation(7L, 0L)).thenReturn(15L);
        when(stripeRefundService.submitReservedRefund(15L)).thenThrow(
                new RefundReconciliationRequiredException(new IllegalStateException("Stripe unavailable")));
        when(refundTransactionService.loadRefundForReconciliation(15L)).thenReturn(
                new RefundTransactionService.RefundLookupTarget(15L, persistedStatus, "re_saved", "pi_saved"));

        AdminCancellationResult result = orderCancellationService.cancelGuestOrder(7L, 0L);

        assertEquals(new RefundResult(15L, "re_saved", persistedStatus), result.refundResult());
    }

    @Test
    void shouldPropagateAlreadySubmittedRefundWithoutReconciliation() {
        RefundAlreadySubmittedException failure = new RefundAlreadySubmittedException();
        when(orderService.prepareAdminCancellation(7L, 0L)).thenReturn(15L);
        when(stripeRefundService.submitReservedRefund(15L)).thenThrow(failure);

        assertSame(failure, assertThrows(RefundAlreadySubmittedException.class,
                () -> orderCancellationService.cancelRegisteredOrder(7L, 0L)));
        verifyNoInteractions(refundTransactionService);
    }
}
