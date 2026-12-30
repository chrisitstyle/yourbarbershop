package pl.barbershopproject.barbershop.order;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import pl.barbershopproject.barbershop.appointment.exception.AppointmentSlotTakenException;
import pl.barbershopproject.barbershop.config.JwtAuthFilter;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyConflictException;
import pl.barbershopproject.barbershop.idempotency.exception.IdempotencyRequestNotFoundException;
import pl.barbershopproject.barbershop.offer.exception.OfferNotFoundException;
import pl.barbershopproject.barbershop.order.dto.OrderCreationDTO;
import pl.barbershopproject.barbershop.order.dto.OrderCreationResponseDTO;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.exception.InvalidOrderStatusException;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.order.exception.OrderNotFoundException;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.payment.exception.PaymentNotFoundException;
import pl.barbershopproject.barbershop.user.exception.UserNotFoundException;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.utils.TestClockConfig;
import pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@WebMvcTest(
        controllers = OrderController.class,
        excludeAutoConfiguration = {
                OAuth2ClientWebSecurityAutoConfiguration.class
        }
)
@AutoConfigureMockMvc(addFilters = false)
@Import(TestClockConfig.class)
class OrderControllerTest {

    private static final String IDEMPOTENCY_KEY = "order-controller-test-key";
    private static final String TOO_LONG_IDEMPOTENCY_KEY = "a".repeat(256);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private Clock clock;
    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private OrderService orderService;
    @MockitoBean
    private OrderQueryService orderQueryService;
    @MockitoBean
    private JwtService jwtService;
    @MockitoBean
    private JwtAuthFilter jwtAuthFilter;
    @MockitoBean
    private StringRedisTemplate stringRedisTemplate;

    @Test
    void addOrder_RejectsVisitAtCurrentLocalTime() throws Exception {
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        OrderCreationDTO order = new OrderCreationDTO(1L, now, PaymentMethod.GOTOWKA);

        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(order)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].fieldName").value("order"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].errorMessage").value("Data wizyty musi być w przyszłości"));

        verifyNoInteractions(orderService);
    }

    @Test
    void addOrder_ReturnsCreated() throws Exception {
        // given
        LocalDateTime nextSecond = LocalDateTime.now(clock.withZone(BUSINESS_ZONE)).plusSeconds(1);
        OrderCreationDTO inputDto = new OrderCreationDTO(1L, nextSecond, PaymentMethod.GOTOWKA);

        OrderCreationResponseDTO responseDTO = new OrderCreationResponseDTO(
                        10L,
                        PaymentMethod.GOTOWKA,
                        PaymentStatus.NIE_WYMAGANA,
                        null);

        when(orderService.addOrder(
                any(OrderCreationDTO.class),
                eq(IDEMPOTENCY_KEY)
        )).thenReturn(responseDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andExpect(MockMvcResultMatchers.header().exists("Location"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.orderId").value(10L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        verify(orderService).addOrder(inputDto, IDEMPOTENCY_KEY);
    }

    @Test
    void addOrder_ReturnsBadRequest_WhenIdempotencyKeyIsMissing()
            throws Exception {
        // given
        OrderCreationDTO inputDto = OrderTestEntities.createOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        verifyNoInteractions(orderService);
    }

    @Test
    void addOrder_ReturnsBadRequest_WhenIdempotencyKeyIsBlank()
            throws Exception {
        // given
        OrderCreationDTO inputDto =
                OrderTestEntities.createOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].fieldName")
                        .value("Idempotency-Key"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].errorMessage")
                        .value("Idempotency-Key nie może być pusty"));

        verifyNoInteractions(orderService);
    }

    @Test
    void addOrder_ReturnsBadRequest_WhenIdempotencyKeyIsTooLong()
            throws Exception {
        // given
        OrderCreationDTO inputDto =
                OrderTestEntities.createOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header(
                                "Idempotency-Key",
                                TOO_LONG_IDEMPOTENCY_KEY
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].fieldName")
                        .value("Idempotency-Key"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].errorMessage")
                        .value(
                                "Idempotency-Key nie może przekraczać 255 znaków"
                        ));

        verifyNoInteractions(orderService);
    }

    @Test
    void getAllOrders_ReturnsAllOrders_WhenNoStatusParam() throws Exception {
        // given
        OrderDTO orderDTO = OrderTestEntities.createOrderDTO();

        when(orderQueryService.getAllOrders()).thenReturn(List.of(orderDTO));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/orders"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.size()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].idOrder").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].user.firstname").value("John"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].offer.kind").value("test_kind"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].orderStatus").value("NOWE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOWE", "nowe", "NoWe"})
    void getAllOrders_ReturnsFilteredOrders_WhenStatusParamProvided(String statusParam) throws Exception {
        // given
        OrderDTO orderDTO = OrderTestEntities.createOrderDTO();

        when(orderQueryService.getOrdersByStatus(OrderStatus.NOWE))
                .thenReturn(List.of(orderDTO));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/orders")
                        .queryParam("orderStatus", statusParam))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.size()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].orderStatus").value("NOWE"));

        verify(orderQueryService).getOrdersByStatus(OrderStatus.NOWE);
    }

    @Test
    void getSingleOrder_ReturnsOrderDTO() throws Exception {
        // given
        OrderDTO orderDTO = OrderTestEntities.createOrderDTO();

        when(orderQueryService.getSingleOrder(1L)).thenReturn(orderDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/orders/1"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idOrder").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.orderDate").value("2026-01-16T15:00:00"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.visitDate").value("2026-10-17T17:00:00"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.user.email").value("johndoe@example.com"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.offer.cost").value(120.0));
    }

    @Test
    void updateOrder_ReturnsUpdatedOrder() throws Exception {
        // given
        OrderUpdatedRequestDTO inputDto = OrderTestEntities.createOrderUpdatedRequestDTO();

        OrderDTO responseDTO = OrderTestEntities.createOrderDTO();

        when(orderService.updateOrder(
                any(OrderUpdatedRequestDTO.class),
                eq(10L)
        )).thenReturn(responseDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.put("/orders/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idOrder")
                        .value(responseDTO.idOrder()));

        verify(orderService).updateOrder(
                any(OrderUpdatedRequestDTO.class),
                eq(10L)
        );
    }

    @Test
    void deleteOrderById_ReturnsConflictWithMessage_WhenDeletionIsNotAllowed() throws Exception {
        doThrow(new OrderDeletionNotAllowedException()).when(orderService).deleteOrderById(1L);

        mockMvc.perform(MockMvcRequestBuilders.delete("/orders/1"))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Można usunąć tylko nieopłacone rezerwacje z płatnością na miejscu"));
    }

    @Test
    void deleteOrderById_ReturnsNoContent() throws Exception {
        // given
        doNothing().when(orderService).deleteOrderById(10L);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.delete("/orders/10"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    @Test
    void invalidStatusFilterReturnsAvailableStatuses() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/orders").param("orderStatus", "invalid"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(result -> assertInstanceOf(
                        InvalidOrderStatusException.class, result.getResolvedException()))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Dostępne statusy zamówienia: [NOWE, ZREALIZOWANE, ANULOWANE]"));

        verifyNoInteractions(orderQueryService);
    }

    @ParameterizedTest
    @MethodSource("creationErrors")
    void orderCreationErrorsKeepTheirJsonContract(RuntimeException error, HttpStatus status, String message)
            throws Exception {
        when(orderService.addOrder(any(OrderCreationDTO.class), eq(IDEMPOTENCY_KEY))).thenThrow(error);
        var order = OrderTestEntities.createOrderCreationDTO();

        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(order)))
                .andExpect(MockMvcResultMatchers.status().is(status.value()))
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$", org.hamcrest.Matchers.aMapWithSize(error instanceof AppointmentSlotTakenException ? 4 : 3)))
                .andExpect(MockMvcResultMatchers.jsonPath("$.message").value(message))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value(status.name()))
                .andExpect(MockMvcResultMatchers.jsonPath("$.timestamp").isString())
                .andExpect(error instanceof AppointmentSlotTakenException
                        ? MockMvcResultMatchers.jsonPath("$.code").value("APPOINTMENT_SLOT_TAKEN")
                        : MockMvcResultMatchers.jsonPath("$.code").doesNotExist());
    }

    private static Stream<Arguments> creationErrors() {
        return Stream.of(
                Arguments.of(new UserNotFoundException(), HttpStatus.NOT_FOUND, "Użytkownik o podanym ID nie istnieje"),
                Arguments.of(new OfferNotFoundException(7L), HttpStatus.NOT_FOUND, "Oferta o ID: 7 nie istnieje"),
                Arguments.of(new PaymentNotFoundException(8L), HttpStatus.NOT_FOUND, "Nie znaleziono płatności o ID: 8"),
                Arguments.of(new IdempotencyRequestNotFoundException(9L), HttpStatus.NOT_FOUND,
                        "Nie znaleziono żądania idempotentnego o ID: 9"),
                Arguments.of(IdempotencyConflictException.alreadyProcessing(), HttpStatus.CONFLICT,
                        "Żądanie z tym Idempotency-Key jest już przetwarzane"),
                Arguments.of(new AppointmentSlotTakenException(LocalDateTime.of(2026, 8, 10, 9, 0)),
                        HttpStatus.CONFLICT, "Termin 2026-08-10T09:00 jest już zajęty"));
    }

    @Test
    void getSingleOrder_ReturnsNotFound_WhenOrderDoesNotExist()
            throws Exception {
        // given
        when(orderQueryService.getSingleOrder(99L))
                .thenThrow(new OrderNotFoundException(99L));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/orders/99"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.timestamp").isString())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Zamówienie o ID: 99 nie istnieje"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status")
                        .value("NOT_FOUND"));
    }

    @Test
    void addOrder_ReturnsBadRequest_WhenIllegalArgumentException()
            throws Exception {
        // given
        OrderCreationDTO invalidDto = OrderTestEntities.createOrderCreationDTO();

        when(orderService.addOrder(
                any(OrderCreationDTO.class),
                eq(IDEMPOTENCY_KEY)
        )).thenThrow(new IllegalArgumentException("Nieprawidłowa data wizyty"));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/orders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Nieprawidłowa data wizyty"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status")
                        .value("BAD_REQUEST"));
    }
}
