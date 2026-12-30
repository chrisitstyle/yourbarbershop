package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.orderBuilder;

/** Exercises DTO mapping and canonical status keys without starting Valkey or Spring. */
@ExtendWith(MockitoExtension.class)
class OrderQueryServiceTest {
    @Mock private OrderRepository orderRepository;
    @Mock private OrderCache cache;
    @InjectMocks private OrderQueryService queries;
    private final Order order = orderBuilder().idOrder(1L).build();

    private void miss(String key) {
        when(cache.get(eq(key), any())).thenAnswer(call -> call.getArgument(1, Supplier.class).get());
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void cacheHitUsesCanonicalStatusWithoutReadingTheDatabase(OrderStatus status) {
        List<OrderDTO> cached = List.of();
        doReturn(cached).when(cache).get(eq("status_" + status.name()), any());
        assertSame(cached, queries.getOrdersByStatus(status));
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

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void cacheMissUsesTheSameStatusForTheKeyAndRepository(OrderStatus status) {
        miss("status_" + status.name());
        order.setOrderStatus(status);
        when(orderRepository.findOrdersByStatus(status)).thenReturn(List.of(order));

        List<OrderDTO> result = queries.getOrdersByStatus(status);

        assertEquals(1, result.size());
        assertEquals(status, result.getFirst().orderStatus());
        verify(orderRepository).findOrdersByStatus(status);
    }
}
