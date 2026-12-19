package pl.barbershopproject.barbershop.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pl.barbershopproject.barbershop.config.TimeConfig.BUSINESS_ZONE;
import static pl.barbershopproject.barbershop.utils.testentities.GuestOrderTestEntities.createGuestOrder;
import static pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities.createOrder;

/**
 * Exercises HTTP serialization after the repository or service transaction has ended.
 * Fixtures must be committed before each request, so the test itself must not run in a transaction.
 */
class PersistenceReadIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private UserRepository users;
    @Autowired
    private OfferRepository offers;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private GuestOrderRepository guestOrders;
    @Autowired
    private ObjectMapper mapper;

    private MockMvc mvc;
    private Cache orderCache;
    private User customer;
    private Offer offer;
    private LocalDateTime now;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context, @Autowired JwtService jwtService,
               @Autowired CacheManager cacheManager) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        var admin = users.findByEmail("admin@test.com").orElseThrow();
        String bearer = "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(admin));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(get("/").header("Authorization", bearer))
                .apply(springSecurity()).build();
        orderCache = requireNonNull(cacheManager.getCache("orders"));
        orderCache.invalidate();
        customer = users.findByEmail("johndoe@example.com").orElseThrow();
        offer = offers.findAll().getFirst();
        now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
    }

    @AfterEach
    void clearOrderCache() {
        orderCache.invalidate();
    }

    /** User history exposes the current offer and each booking's payment without traversing back to the user. */
    @Test
    void shouldSerializeUserHistoryOnListDetailAndProfileUpdate() throws Exception {
        Long first = saveOrder(1, OrderStatus.NOWE);
        Long second = saveOrder(2, OrderStatus.ZREALIZOWANE);
        String userPath = "$[?(@.idUser == " + customer.getIdUser() + ")]";

        mvc.perform(get("/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(userPath + ".userOrders[*].idOrder")
                        .value(containsInAnyOrder(first.intValue(), second.intValue())))
                .andExpect(jsonPath("$..password").doesNotExist());
        mvc.perform(get("/users/{id}", customer.getIdUser()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userOrders.length()").value(2))
                .andExpect(jsonPath("$.userOrders[*].offer.kind")
                        .value(containsInAnyOrder(offer.getKind(), offer.getKind())))
                .andExpect(jsonPath("$.userOrders[*].paymentStatus")
                        .value(containsInAnyOrder("NIE_WYMAGANA", "NIE_WYMAGANA")))
                .andExpect(jsonPath("$.userOrders[*].user").doesNotExist());

        var update = new UserProfileUpdateRequestDTO("Updated", customer.getLastname(), customer.getEmail());
        mvc.perform(put("/users/{id}", customer.getIdUser()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstname").value(update.firstname()))
                .andExpect(jsonPath("$.userOrders[*].idOrder")
                        .value(containsInAnyOrder(first.intValue(), second.intValue())));
    }

    /** A later catalogue edit must not change the booked offer returned by the order endpoints. */
    @Test
    void shouldPreserveBookedOfferAndPaymentAcrossCachedReadsAndUpdate() throws Exception {
        Long id = saveOrder(1, OrderStatus.NOWE);
        Long other = saveOrder(2, OrderStatus.ZREALIZOWANE);
        String bookedName = offer.getKind();
        offer.setKind("Renamed service");
        offers.saveAndFlush(offer);

        String list = mvc.perform(get("/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].idOrder").value(containsInAnyOrder(id.intValue(), other.intValue())))
                .andReturn().getResponse().getContentAsString();
        String detail = mvc.perform(get("/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.offer.kind").value(bookedName))
                .andExpect(jsonPath("$.offer.cost").value(offer.getCost().doubleValue()))
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"))
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(orderCache.get("all")).isNotNull();
            assertThat(orderCache.get(id)).isNotNull();
        });
        mvc.perform(get("/orders")).andExpect(status().isOk()).andExpect(content().string(list));
        mvc.perform(get("/orders/{id}", id)).andExpect(status().isOk()).andExpect(content().string(detail));
        mvc.perform(get("/orders").param("orderStatus", "NOWE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].idOrder").value(id))
                .andExpect(jsonPath("$[0].offer.kind").value(bookedName));

        var update = new OrderUpdatedRequestDTO(offer.getIdOffer(), now.plusDays(1), OrderStatus.ZREALIZOWANE);
        mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("ZREALIZOWANE"))
                .andExpect(jsonPath("$.offer.kind").value(bookedName))
                .andExpect(jsonPath("$.user.idUser").value(customer.getIdUser()));
    }

    /** Guest orders keep their snapshot and payment fields after the write transaction commits. */
    @Test
    void shouldSerializeGuestOrderListFilterDetailAndUpdate() throws Exception {
        Long id = saveGuestOrder(1, OrderStatus.NOWE);
        Long other = saveGuestOrder(2, OrderStatus.ZREALIZOWANE);
        mvc.perform(get("/guestorders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].idGuestOrder").value(containsInAnyOrder(id.intValue(), other.intValue())));
        mvc.perform(get("/guestorders").param("orderStatus", "NOWE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].idGuestOrder").value(id))
                .andExpect(jsonPath("$[0].paymentMethod").value("GOTOWKA"));
        mvc.perform(get("/guestorders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offer.idOffer").value(offer.getIdOffer()))
                .andExpect(jsonPath("$.offer.kind").value(offer.getKind()))
                .andExpect(jsonPath("$.paymentStatus").value("NIE_WYMAGANA"));

        var update = new GuestOrderUpdateRequestDTO("Updated", "Guest", "500600700", "guest@example.test",
                offer.getIdOffer(), now.plusDays(1), OrderStatus.ZREALIZOWANE);
        mvc.perform(put("/guestorders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstname").value(update.firstname()))
                .andExpect(jsonPath("$.orderStatus").value("ZREALIZOWANE"))
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"));
    }

    /** Persists the owning payment side and the booking in a single repository transaction. */
    private Long saveOrder(int daysAhead, OrderStatus status) {
        var order = createOrder(customer, offer, now, now.plusDays(daysAhead), status);
        Payment payment = cashPayment();
        payment.setOrder(order);
        order.setPayment(payment);
        return orders.saveAndFlush(order).getIdOrder();
    }

    /** Persists a guest booking with the offer snapshot required by the HTTP mapper. */
    private Long saveGuestOrder(int daysAhead, OrderStatus status) {
        var order = createGuestOrder("Test", "Guest", "500600700", "guest@example.test",
                offer, now, now.plusDays(daysAhead), status);
        order.setBookedOffer(BookedOffer.from(offer));
        Payment payment = cashPayment();
        payment.setGuestOrder(order);
        order.setPayment(payment);
        return guestOrders.saveAndFlush(order).getIdGuestOrder();
    }

    private Payment cashPayment() {
        return Payment.builder().paymentMethod(PaymentMethod.GOTOWKA)
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .amount(offer.getCost()).currency("PLN").createdAt(now).build();
    }
}
