package pl.barbershopproject.barbershop.guestorder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import pl.barbershopproject.barbershop.config.JwtAuthFilter;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderCreationResponseDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.guestorder.exception.GuestOrderNotFoundException;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderDTOMapper;
import pl.barbershopproject.barbershop.order.exception.OrderDeletionNotAllowedException;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.utils.TestClockConfig;
import pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;

@WebMvcTest(
        controllers = GuestOrderController.class,
        excludeAutoConfiguration = {
                OAuth2ClientWebSecurityAutoConfiguration.class
        }
)
@AutoConfigureMockMvc(addFilters = false)
@Import(TestClockConfig.class)
class GuestOrderControllerTest {

    private static final String IDEMPOTENCY_KEY = "guest-order-controller-test-key";
    private static final String TOO_LONG_IDEMPOTENCY_KEY = "a".repeat(256);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private Clock clock;

    @MockitoBean
    private GuestOrderService guestOrderService;
    @MockitoBean
    private JwtService jwtService;
    @MockitoBean
    private JwtAuthFilter jwtAuthFilter;
    @MockitoBean
    private StringRedisTemplate stringRedisTemplate;

    private GuestOrderCreationDTO visitFromNow(long seconds) {
        var guest = GuestOrderTestEntities.createGuestOrderCreationDTO();
        var visitDate = LocalDateTime.now(clock.withZone(BUSINESS_ZONE)).plusSeconds(seconds);
        return new GuestOrderCreationDTO(guest.firstname(), guest.lastname(), guest.phonenumber(),
                guest.email(), guest.idOffer(), visitDate, guest.paymentMethod());
    }

    @ParameterizedTest
    @ValueSource(longs = {-1800, 0})
    void addGuestOrderRejectsPastAndCurrentSalonTime(long seconds) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(visitFromNow(seconds))))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].errorMessage").value("Data wizyty musi być w przyszłości"));

        verifyNoInteractions(guestOrderService);
    }

    @Test
    void addGuestOrder_ReturnsCreated() throws Exception {
        // given
        GuestOrderCreationDTO inputDto = visitFromNow(1);

        GuestOrderCreationResponseDTO responseDTO = GuestOrderTestEntities.createGuestOrderCreationResponseDTO();

        when(guestOrderService.addGuestOrder(
                any(GuestOrderCreationDTO.class),
                eq(IDEMPOTENCY_KEY)
        )).thenReturn(responseDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
                        .header(
                                "Idempotency-Key",
                                IDEMPOTENCY_KEY
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andExpect(MockMvcResultMatchers.header().exists("Location"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.guestOrderId").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        verify(guestOrderService).addGuestOrder(inputDto, IDEMPOTENCY_KEY);
    }

    @Test
    void addGuestOrder_ReturnsBadRequest_WhenIdempotencyKeyIsMissing()
            throws Exception {
        // given
        GuestOrderCreationDTO inputDto = GuestOrderTestEntities.createGuestOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        verifyNoInteractions(guestOrderService);
    }

    @Test
    void addGuestOrder_ReturnsBadRequest_WhenIdempotencyKeyIsBlank()
            throws Exception {
        // given
        GuestOrderCreationDTO inputDto =
                GuestOrderTestEntities.createGuestOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].fieldName")
                        .value("Idempotency-Key"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].errorMessage")
                        .value("Idempotency-Key nie może być pusty"));

        verifyNoInteractions(guestOrderService);
    }

    @Test
    void addGuestOrder_ReturnsBadRequest_WhenIdempotencyKeyIsTooLong()
            throws Exception {
        // given
        GuestOrderCreationDTO inputDto =
                GuestOrderTestEntities.createGuestOrderCreationDTO();

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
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

        verifyNoInteractions(guestOrderService);
    }

    @Test
    void getAllGuestOrders_ReturnsAll_WhenNoStatusParam() throws Exception {
        // given
        GuestOrderDTO guestOrderDTO = GuestOrderTestEntities.createGuestOrderDTO();

        when(guestOrderService.getAllGuestOrders())
                .thenReturn(List.of(guestOrderDTO));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/guestorders"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.size()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].firstname").value("GuestJohn"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].paymentMethod").value("GOTOWKA"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].paymentStatus").value("NIE_WYMAGANA"));

        verify(guestOrderService).getAllGuestOrders();
    }

    @Test
    void getAllGuestOrders_ReturnsFiltered_WhenStatusParamProvided() throws Exception {
        // given
        GuestOrderDTO guestOrderDTO = GuestOrderTestEntities.createGuestOrderDTO();

        OrderStatus orderStatusParam = OrderStatus.NOWE;

        when(guestOrderService.getGuestOrdersByStatus(orderStatusParam))
                .thenReturn(List.of(guestOrderDTO));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/guestorders")
                        .queryParam("orderStatus", "NOWE"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.size()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].orderStatus").value("NOWE"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].paymentMethod").value("GOTOWKA"));

        verify(guestOrderService).getGuestOrdersByStatus(orderStatusParam);
    }

    @Test
    void getGuestOrder_ReturnsOrder_WhenExists() throws Exception {
        // given
        GuestOrderDTO guestOrderDTO = GuestOrderTestEntities.createGuestOrderDTO();

        when(guestOrderService.getGuestOrder(1L))
                .thenReturn(guestOrderDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/guestorders/1"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idGuestOrder").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.orderDate").value("2026-01-16T15:00:00"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.visitDate").value("2026-10-17T17:00:00"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.lastname").value("GuestDoe"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));
    }

    @Test
    void updateGuestOrder_ReturnsUpdatedOrder() throws Exception {
        // given
        GuestOrderUpdateRequestDTO inputDto = GuestOrderTestEntities.createGuestOrderUpdateRequestDTO();

        GuestOrder updatedOrder = GuestOrderTestEntities.guestOrderBuilder()
                .firstname("updated_firstname")
                .build();

        GuestOrderDTO responseDTO =
                GuestOrderDTOMapper.toDTO(updatedOrder);

        when(guestOrderService.updateGuestOrder(
                any(GuestOrderUpdateRequestDTO.class),
                eq(1L)
        )).thenReturn(responseDTO);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.put("/guestorders/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inputDto)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idGuestOrder").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.firstname").value("updated_firstname"));
    }

    @Test
    void deleteGuestOrderById_ReturnsConflictWithMessage_WhenDeletionIsNotAllowed() throws Exception {
        doThrow(new OrderDeletionNotAllowedException()).when(guestOrderService).deleteGuestOrderById(1L);

        mockMvc.perform(MockMvcRequestBuilders.delete("/guestorders/1"))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Można usunąć tylko nieopłacone rezerwacje z płatnością na miejscu"));
    }

    @Test
    void deleteGuestOrderById_ReturnsNoContent() throws Exception {
        // given
        doNothing()
                .when(guestOrderService)
                .deleteGuestOrderById(1L);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.delete("/guestorders/1"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    @Test
    void getGuestOrder_ReturnsNotFound_WhenGuestOrderDoesNotExist()
            throws Exception {
        // given
        when(guestOrderService.getGuestOrder(99L))
                .thenThrow(new GuestOrderNotFoundException(99L));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/guestorders/99"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Nie znaleziono zamówienia gościa o ID: 99"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status")
                        .value("NOT_FOUND"));
    }

    @Test
    void addGuestOrder_ReturnsBadRequest_WhenIllegalArgumentException() throws Exception {
        // given
        GuestOrderCreationDTO invalidDto = GuestOrderTestEntities.createGuestOrderCreationDTO();

        when(guestOrderService.addGuestOrder(
                any(GuestOrderCreationDTO.class),
                eq(IDEMPOTENCY_KEY)
        )).thenThrow(new IllegalArgumentException(
                "Nieprawidłowy numer telefonu"));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/guestorders")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidDto)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message")
                        .value("Nieprawidłowy numer telefonu"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status")
                        .value("BAD_REQUEST"));
    }
}
