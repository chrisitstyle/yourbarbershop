package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.orderBuilder;

/** Exercises DTO mapping and status validation on misses without starting Valkey or Spring. */
@ExtendWith(MockitoExtension.class)
class OrderQueryServiceTest {
    @Mock private OrderRepository orderRepository;
    @Mock private OrderCache cache;
    @InjectMocks private OrderQueryService queries;
    private final Order order = orderBuilder().idOrder(1L).build();

    private void miss(String key) {
        when(cache.get(eq(key), any())).thenAnswer(call -> call.getArgument(1, Supplier.class).get());
    }

    @Test
    void cacheHitUsesCanonicalStatusWithoutReadingTheDatabase() {
        List<OrderDTO> cached = List.of();
        doReturn(cached).when(cache).get(eq("status_NOWE"), any());
        assertSame(cached, queries.getOrdersByStatus("nowe"));
        verifyNoInteractions(orderRepository);
    }

    @Test
    void getAllOrders_ShouldReturnListOfOrderDTOs() {
        miss("all");
        when(orderRepository.findAll()).thenReturn(List.of(order));

        List<OrderDTO> result = queries.getAllOrders();

        assertEquals(1, result.size());
        assertEquals(order.getIdOrder(), result.getFirst().idOrder());
        assertEquals(order.getBookedOffer().getName(), result.getFirst().offer().kind());
        assertEquals(order.getBookedOffer().getPrice(), result.getFirst().offer().cost());

        verify(orderRepository).findAll();
    }

    @Test
    void getSingleOrder_ShouldReturnOrderDTO_WhenOrderExists() {
        miss("1");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        OrderDTO result = queries.getSingleOrder(1L);

        assertNotNull(result);
        assertEquals(order.getIdOrder(), result.idOrder());
        assertEquals(order.getBookedOffer().getName(), result.offer().kind());
        assertEquals(order.getBookedOffer().getPrice(), result.offer().cost());

        verify(orderRepository).findById(1L);
    }

    @Test
    void getSingleOrder_ShouldThrowException_WhenOrderNotFound() {
        miss("2");
        when(orderRepository.findById(2L))
                .thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(
                OrderNotFoundException.class,
                () -> queries.getSingleOrder(2L));

        assertEquals("Zamówienie o ID: 2 nie istnieje", exception.getMessage());

        verify(orderRepository).findById(2L);
    }

    @Test
    void getOrdersByStatus_ShouldReturnFilteredOrders() {
        miss("status_NOWE");
        when(orderRepository.findOrdersByStatus(OrderStatus.NOWE)).thenReturn(List.of(order));

        List<OrderDTO> result = queries.getOrdersByStatus("NOWE");

        assertEquals(1, result.size());
        assertEquals(OrderStatus.NOWE, result.getFirst().orderStatus());

        verify(orderRepository).findOrdersByStatus(OrderStatus.NOWE);
    }

    @Test
    void getOrdersByStatus_ShouldReturnFilteredOrders_WhenStatusHasLowerCaseLetters() {
        miss("status_NOWE");
        when(orderRepository.findOrdersByStatus(OrderStatus.NOWE)).thenReturn(List.of(order));

        List<OrderDTO> result = queries.getOrdersByStatus("nowe");

        assertEquals(1, result.size());
        assertEquals(OrderStatus.NOWE, result.getFirst().orderStatus());

        verify(orderRepository).findOrdersByStatus(OrderStatus.NOWE);
    }

    @Test
    void getOrdersByStatus_ShouldThrowException_ForInvalidStatus() {
        InvalidOrderStatusException exception = assertThrows(InvalidOrderStatusException.class,
                () -> queries.getOrdersByStatus("invalid"));

        assertEquals("Dostępne statusy zamówienia: [NOWE, ZREALIZOWANE, ANULOWANE]", exception.getMessage());

        verify(orderRepository, never()).findOrdersByStatus(any());
        verifyNoInteractions(cache);
    }
}
