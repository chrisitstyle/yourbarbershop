package pl.barbershopproject.barbershop.order;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;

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
     * @param orderStatus validated status shared by the cache key and repository filter
     * @return matching orders, including an empty list when no orders match
     */
    public List<OrderDTO> getOrdersByStatus(OrderStatus orderStatus) {
        String cacheKey = "status_" + orderStatus.name();
        return cache.get(cacheKey, () -> orders.findOrdersByStatus(orderStatus).stream()
                .map(OrderDTOMapper::toDTO)
                .toList());
    }
}
