package pl.barbershopproject.barbershop.order;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;
import java.util.Locale;

/** Reads registered orders with their booked service snapshots, including orders without a customer or payment. */
@Service
@RequiredArgsConstructor
class OrderQueryService {
    private final OrderRepository orders;
    private final OrderCache cache;

    /** @return all registered orders, including those without a linked account or payment */
    public List<OrderDTO> getAllOrders() {
        return cache.get("all", () -> orders.findAll().stream().map(OrderDTOMapper::toDTO).toList());
    }

    /**
     * @param idOrder registered order identifier
     * @return current order details
     * @throws OrderNotFoundException if the order no longer exists
     */
    public OrderDTO getSingleOrder(Long idOrder) {
        return cache.get(idOrder.toString(), () -> OrderDTOMapper.toDTO(orders.findById(idOrder)
                .orElseThrow(() -> new OrderNotFoundException(idOrder))));
    }

    /**
     * @param orderStatus case-insensitive appointment status
     * @return matching orders, including an empty list when no orders match
     * @throws InvalidOrderStatusException if the filter is not a supported status
     */
    public List<OrderDTO> getOrdersByStatus(String orderStatus) {
        OrderStatus status;
        try {
            status = OrderStatus.valueOf(orderStatus.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException _) {
            throw new InvalidOrderStatusException();
        }
        return cache.get("status_" + status.name(), () -> orders.findOrdersByStatus(status).stream()
                .map(OrderDTOMapper::toDTO).toList());
    }
}
