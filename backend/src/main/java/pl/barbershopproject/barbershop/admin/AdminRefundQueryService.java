
package pl.barbershopproject.barbershop.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistoryItemDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistoryResponseDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundHistorySummaryDTO;
import pl.barbershopproject.barbershop.admin.dto.AdminRefundResponseDTO;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefund;
import pl.barbershopproject.barbershop.payment.refund.PaymentRefundRepository;
import pl.barbershopproject.barbershop.payment.refund.RefundStatus;
import pl.barbershopproject.barbershop.payment.refund.exception.InvalidRefundHistoryRequestException;
import pl.barbershopproject.barbershop.payment.refund.exception.RefundNotFoundException;

import java.util.EnumSet;

/**
 * Provides read-only access to refund details, history, and statistics.
 */
@Service
@RequiredArgsConstructor
public class AdminRefundQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    private static final EnumSet<RefundStatus> COMPLETED_STATUSES =
            EnumSet.of(RefundStatus.SUCCEEDED);

    private static final EnumSet<RefundStatus> IN_PROGRESS_STATUSES =
            EnumSet.of(
                    RefundStatus.REQUESTED,
                    RefundStatus.SUBMITTING,
                    RefundStatus.PENDING);

    private static final EnumSet<RefundStatus> ATTENTION_REQUIRED_STATUSES =
            EnumSet.of(
                    RefundStatus.FAILED,
                    RefundStatus.CANCELED,
                    RefundStatus.REQUIRES_ACTION,
                    RefundStatus.RECONCILIATION_REQUIRED);

    private final PaymentRefundRepository paymentRefundRepository;

    /**
     * Returns the latest persisted details of a single refund.
     *
     * @param refundId refund identifier
     * @return persisted refund details
     */
    @Transactional(readOnly = true)
    public AdminRefundResponseDTO getRefundDetails(Long refundId) {
        PaymentRefund refund = paymentRefundRepository
                .findById(refundId)
                .orElseThrow(() -> new RefundNotFoundException(refundId));

        return AdminRefundResponseDTO.from(refund);
    }

    /**
     * Returns paginated refund history with optional filtering.
     * <p>
     * Reservation identifiers are checked against both registered
     * and guest reservations.
     * <p>
     * Summary statistics cover all persisted refunds, regardless
     * of the currently selected history filters.
     *
     * @param refundStatus optional exact refund status
     * @param reservationId optional reservation identifier
     * @param page zero-based page index
     * @param size requested page size
     * @return filtered refund history with global summary statistics
     * @throws InvalidRefundHistoryRequestException if the page, size or reservation identifier is out of range
     */
    @Transactional(readOnly = true)
    public AdminRefundHistoryResponseDTO getRefundHistory(
            RefundStatus refundStatus,
            Long reservationId,
            int page,
            int size
    ) {
        validatePaginationParameters(page, size);
        validateReservationId(reservationId);

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("requestedAt"),
                        Sort.Order.desc("idPaymentRefund")));

        Page<AdminRefundHistoryItemDTO> refundPage = paymentRefundRepository
                .findRefundHistory(refundStatus, reservationId, pageable)
                .map(AdminRefundHistoryItemDTO::fromHistoryRow);

        AdminRefundHistorySummaryDTO summary = getRefundHistorySummary();

        return AdminRefundHistoryResponseDTO.from(refundPage, summary);
    }

    /**
     * Counts refunds by processing outcome for dashboard statistics.
     */
    private AdminRefundHistorySummaryDTO getRefundHistorySummary() {
        long completedRefunds = paymentRefundRepository.countByRefundStatusIn(COMPLETED_STATUSES);

        long refundsInProgress = paymentRefundRepository.countByRefundStatusIn(IN_PROGRESS_STATUSES);

        long refundsRequiringAttention = paymentRefundRepository.countByRefundStatusIn(
                        ATTENTION_REQUIRED_STATUSES);

        return new AdminRefundHistorySummaryDTO(
                completedRefunds,
                refundsInProgress,
                refundsRequiringAttention);
    }

    /**
     * Prevents invalid or excessively large paginated queries.
     */
    private void validatePaginationParameters(int page, int size) {
        if (page < 0) {
            throw new InvalidRefundHistoryRequestException("Numer strony nie może być ujemny");
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRefundHistoryRequestException("Liczba elementów na stronie musi wynosić od 1 do "
                            + MAX_PAGE_SIZE);
        }
    }

    /**
     * Validates the optional reservation identifier filter.
     */
    private void validateReservationId(Long reservationId) {
        if (reservationId != null && reservationId <= 0) {
            throw new InvalidRefundHistoryRequestException("ID rezerwacji musi być większe od zera");
        }
    }
}
