package pl.barbershopproject.barbershop.integration;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.guestorder.GuestOrder;
import pl.barbershopproject.barbershop.guestorder.GuestOrderRepository;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderDTO;
import pl.barbershopproject.barbershop.guestorder.dto.GuestOrderUpdateRequestDTO;
import pl.barbershopproject.barbershop.guestorder.mapper.GuestOrderDTOMapper;
import pl.barbershopproject.barbershop.integration.SqlStatementRecorder.Measurement;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.order.dto.OrderDTO;
import pl.barbershopproject.barbershop.order.dto.OrderUpdatedRequestDTO;
import pl.barbershopproject.barbershop.order.mapper.OrderDTOMapper;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.security.UserPrincipal;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.user.UserRepository;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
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
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private TransactionTemplate transactions;

    private MockMvc mvc;
    private Cache orderCache;
    private User customer;
    private Offer offer;
    private LocalDateTime now;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context, @Autowired JwtService jwtService,
               @Autowired CacheManager cacheManager) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        User admin = users.findByEmail("admin@test.com").orElseThrow();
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

    /** User history exposes the booked offer and each booking's payment without traversing back to the user. */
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

        UserProfileUpdateRequestDTO update = new UserProfileUpdateRequestDTO(
                "Updated", customer.getLastname(), customer.getEmail());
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

        OrderUpdatedRequestDTO update = new OrderUpdatedRequestDTO(
                offer.getIdOffer(), now.plusDays(1), OrderStatus.ZREALIZOWANE, 0L);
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

        GuestOrderUpdateRequestDTO update = new GuestOrderUpdateRequestDTO(
                "Updated", "Guest", "500600700", "guest@example.test",
                offer.getIdOffer(), now.plusDays(1), OrderStatus.ZREALIZOWANE, 0L);
        mvc.perform(put("/guestorders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstname").value(update.firstname()))
                .andExpect(jsonPath("$.orderStatus").value("ZREALIZOWANE"))
                .andExpect(jsonPath("$.paymentMethod").value("GOTOWKA"));
    }

    @Test
    void deletedOfferAndMissingPaymentPreserveTheSnapshotInOrdersAndUserHistory() throws Exception {
        offer.setDurationMinutes(35);
        offer.setBufferMinutes(10);
        offers.saveAndFlush(offer);

        Order order = createOrder(customer, offer, now, now.plusDays(1), OrderStatus.NOWE);
        GuestOrder guestOrder = createGuestOrder("Test", "Guest", "500600700", null,
                offer, now, now.plusDays(2), OrderStatus.NOWE);
        guestOrder.setBookedOffer(BookedOffer.from(offer));

        Long orderId = orders.saveAndFlush(order).getIdOrder();
        Long guestOrderId = guestOrders.saveAndFlush(guestOrder).getIdGuestOrder();
        offers.deleteById(offer.getIdOffer());

        JsonNode registered = readDetails("/orders/{id}", orderId);
        JsonNode guest = readDetails("/guestorders/{id}", guestOrderId);
        JsonNode profile = readDetails("/users/{id}", customer.getIdUser());

        assertThat(registered.at("/user/email").asString()).isEqualTo(customer.getEmail());
        assertThat(guest.path("email").isNull()).isTrue();
        assertThat(guest.path("phonenumber").asString()).isEqualTo("500600700");
        assertThat(profile.at("/userOrders/0/idOrder").asLong()).isEqualTo(orderId);

        for (JsonNode booking : List.of(registered, guest, profile.at("/userOrders/0"))) {
            assertThat(booking.path("paymentMethod").isNull()).isTrue();
            assertThat(booking.path("paymentStatus").isNull()).isTrue();
            assertThat(booking.at("/offer/idOffer").isNull()).isTrue();
            assertThat(booking.at("/offer/kind").asString()).isEqualTo(offer.getKind());
            assertThat(booking.at("/offer/cost").asDouble()).isEqualTo(offer.getCost().doubleValue());
            assertThat(booking.at("/offer/durationMinutes").asInt()).isEqualTo(35);
            assertThat(booking.at("/offer/bufferMinutes").asInt()).isEqualTo(10);
        }
    }

    @Test
    void statusFiltersKeepDistinctOpenApiContracts() throws Exception {
        JsonNode docs = mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        JsonNode registered = docs.at("/paths/~1orders/get/parameters/0");
        JsonNode guest = docs.at("/paths/~1guestorders/get/parameters/0");

        for (JsonNode parameter : List.of(registered, guest)) {
            assertThat(parameter.path("name").asString()).isEqualTo("orderStatus");
            assertThat(parameter.path("in").asString()).isEqualTo("query");
            assertThat(parameter.path("required").asBoolean()).isFalse();
            assertThat(parameter.at("/schema/type").asString()).isEqualTo("string");
        }
        assertThat(registered.at("/schema/enum").isMissingNode()).isTrue();
        assertThat(guest.at("/schema/enum").valueStream().map(JsonNode::asString))
                .containsExactly("NOWE", "ZREALIZOWANE", "ANULOWANE");
    }

    @ParameterizedTest
    @CsvSource({"NOWE,nowe,NoWe", "ZREALIZOWANE,zrealizowane,ZrealiZowane", "ANULOWANE,anulowane,Anulowane"})
    void statusFiltersKeepTheirCaseRulesAndCanonicalCacheKeys(
            OrderStatus status, String lowerCase, String mixedCase
    ) throws Exception {
        OrderStatus other = status == OrderStatus.NOWE ? OrderStatus.ANULOWANE : OrderStatus.NOWE;
        Long orderId = saveOrder(1, status);
        Long guestId = saveGuestOrder(1, status);
        saveOrder(2, other);
        saveGuestOrder(2, other);

        Measurement<String> cold = SqlStatementRecorder.measure(() -> mvc
                .perform(get("/orders").param("orderStatus", lowerCase))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].idOrder").value(orderId))
                .andExpect(jsonPath("$[0].orderStatus").value(status.name()))
                .andReturn().getResponse().getContentAsString());

        assertThat(cold.statements()).hasSize(2);
        assertThat(orderCache.get("status_" + status.name())).isNotNull();
        for (String alias : List.of(status.name(), mixedCase)) {
            Measurement<ResultActions> warm = SqlStatementRecorder.measure(() -> mvc
                    .perform(get("/orders").param("orderStatus", alias))
                    .andExpect(status().isOk()).andExpect(content().string(cold.result())));
            assertThat(warm.statements()).containsExactly(cold.statements().getFirst());
        }

        for (String value : List.of(status.name(), " " + status.name() + " ")) {
            mvc.perform(get("/guestorders").param("orderStatus", value))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].idGuestOrder").value(guestId))
                    .andExpect(jsonPath("$[0].orderStatus").value(status.name()));
        }
        assertGuestStatusRejected(lowerCase);
        assertGuestStatusRejected(mixedCase);
    }

    @Test
    void statusFiltersDistinguishEmptyParametersFromWhitespace() throws Exception {
        saveOrder(1, OrderStatus.NOWE);
        saveGuestOrder(1, OrderStatus.NOWE);

        for (String path : List.of("/orders", "/guestorders")) {
            String all = mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andReturn().getResponse().getContentAsString();
            mvc.perform(get(path).param("orderStatus", ""))
                    .andExpect(status().isOk()).andExpect(content().string(all));
            if (path.equals("/guestorders")) {
                mvc.perform(get(path).param("orderStatus", "   "))
                        .andExpect(status().isOk()).andExpect(content().string(all));
            }
        }

        for (String invalid : List.of("UNKNOWN", "   ", " NOWE ")) {
            mvc.perform(get("/orders").param("orderStatus", invalid))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                    .andExpect(jsonPath("$.message").value("Dostępne statusy zamówienia: [NOWE, ZREALIZOWANE, ANULOWANE]"))
                    .andExpect(jsonPath("$.timestamp").isString())
                    .andExpect(jsonPath("$.code").doesNotHaveJsonPath());
        }
        assertGuestStatusRejected("UNKNOWN");
    }

    private void assertGuestStatusRejected(String statusText) throws Exception {
        mvc.perform(get("/guestorders").param("orderStatus", statusText))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Nieprawidłowa wartość parametru: orderStatus"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.code").doesNotHaveJsonPath());
    }


    @Test
    void orderSchemaDocumentsMissingCustomer() throws Exception {
        JsonNode docs = mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        JsonNode schemas = docs.at("/components/schemas");

        assertThat(schemas.at("/OrderDTO/properties/user/$ref").asString())
                .isEqualTo("#/components/schemas/UserInOrderDTO");
        JsonNode customerSchema = schemas.path("UserInOrderDTO");
        assertThat(customerSchema.path("type").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("object", "null");
        assertThat(customerSchema.path("properties").propertyNames())
                .containsExactlyInAnyOrder("idUser", "firstname", "lastname", "email");
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void orderWithoutCustomerRemainsInAllAdminViews(
            boolean withPayment, boolean withCatalogueOffer, @Autowired JdbcTemplate jdbc
    ) throws Exception {
        Long linkedId = saveOrder(1, OrderStatus.ZREALIZOWANE);
        Long orphanId = withPayment
                ? saveOrder(2, OrderStatus.NOWE)
                : orders.saveAndFlush(createOrder(customer, offer, now, now.plusDays(2), OrderStatus.NOWE)).getIdOrder();

        if (!withCatalogueOffer) {
            offers.deleteById(offer.getIdOffer());
        }
        assertThat(jdbc.update("UPDATE user_order SET version = 3 WHERE id_order = ?", orphanId)).isOne();

        // Capture the complete admin response before detaching the customer.
        JsonNode linked = readDetails("/orders/{id}", linkedId);
        ObjectNode expected = (ObjectNode) readDetails("/orders/{id}", orphanId);
        assertThat(expected.at("/user/idUser").asLong()).isEqualTo(customer.getIdUser());
        assertThat(expected.at("/offer/kind").asString()).isEqualTo(offer.getKind());
        assertThat(expected.path("version").asLong()).isEqualTo(3L);
        assertThat(expected.at("/offer/idOffer").isNull()).isEqualTo(!withCatalogueOffer);
        assertThat(expected.path("paymentStatus").isNull()).isEqualTo(!withPayment);
        expected.putNull("user");

        // Simulate a historical row. Direct SQL bypasses normal cache invalidation.
        assertThat(jdbc.update("UPDATE user_order SET id_user = NULL WHERE id_order = ?", orphanId)).isOne();
        orderCache.invalidate();

        assertAll(
                () -> assertList("/orders", List.of(linked, expected), "all"),
                () -> assertList("/orders?orderStatus=NOWE", List.of(expected), "status_NOWE"),
                () -> assertCachedOrderDetails(orphanId, expected)
        );
    }

    @Test
    void cachedOrdersWithoutCustomersRemainAdminOnly(
            @Autowired WebApplicationContext context, @Autowired JwtService jwtService
    ) throws Exception {
        Order order = createOrder(null, offer, now, now.plusDays(1), OrderStatus.NOWE);
        Long orderId = orders.saveAndFlush(order).getIdOrder();
        String customerToken = jwtService.generateAccessToken(UserPrincipal.from(customer));
        MockMvc unauthenticatedMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        for (String path : List.of("/orders", "/orders?orderStatus=NOWE", "/orders/" + orderId)) {
            mvc.perform(get(path)).andExpect(status().isOk());
            unauthenticatedMvc.perform(get(path)).andExpect(status().isUnauthorized());
            unauthenticatedMvc.perform(get(path).header("Authorization", "Bearer " + customerToken))
                    .andExpect(status().isForbidden());
        }
    }

    private void assertCachedOrderDetails(Long orderId, JsonNode expected) throws Exception {
        Measurement<JsonNode> read = SqlStatementRecorder.measure(() -> readDetails("/orders/{id}", orderId));
        assertThat(read.result()).isEqualTo(expected);
        assertThat(read.result().path("user").isNull()).isTrue();
        assertThat(read.statements()).hasSize(2);
        assertThat(read.statements().getFirst()).containsIgnoringCase("from `user`");
        assertThat(read.statements().getLast()).containsIgnoringCase("from user_order");

        Measurement<JsonNode> cached = SqlStatementRecorder.measure(() -> readDetails("/orders/{id}", orderId));
        assertThat(cached.result()).isEqualTo(expected);
        assertThat(cached.statements()).containsExactly(read.statements().getFirst());
    }

    private JsonNode readDetails(String path, Long id) throws Exception {
        MockHttpServletResponse response = mvc.perform(get(path, id))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray());
    }

    /**
     * Compares complete responses against committed fixtures with a fresh persistence context.
     * With no ORDER BY in the list contract, compare elements including their multiplicities.
     */
    @ParameterizedTest
    @CsvSource({"0,0", "1,1", "5,5", "20,20", "100,100", "100,0", "100,1", "100,5", "100,20"})
    void shouldFetchOrdersWithoutPerRowQueries(int total, int matching) {
        List<OrderDTO> registered = new ArrayList<>();
        List<GuestOrderDTO> guests = new ArrayList<>();
        transactions.executeWithoutResult(transaction -> {
            for (int index = 0; index < total; index++) {
                OrderStatus status = index < matching ? OrderStatus.NOWE : OrderStatus.ANULOWANE;
                LocalDateTime visit = now.plusDays(index + 1L);
                Order order = createOrder(customer, offer, now, visit, status);
                GuestOrder guest = createGuestOrder("Test", "Guest", "500600700", "guest@example.test",
                        offer, now, visit, status);
                guest.setBookedOffer(BookedOffer.from(offer));
                order.setPayment(paymentFor(index));
                guest.setPayment(paymentFor(index));
                if (order.getPayment() != null) {
                    order.getPayment().setOrder(order);
                    guest.getPayment().setGuestOrder(guest);
                }
                registered.add(OrderDTOMapper.toDTO(orders.save(order)));
                guests.add(GuestOrderDTOMapper.toDTO(guestOrders.save(guest)));
            }
            offer.setKind("Updated service");
            offer.setCost(offer.getCost().add(BigDecimal.TEN));
            offers.save(offer);
            entityManager.flush();
            entityManager.clear();
        });

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertAll(
                () -> assertList("/orders", registered, "all"),
                () -> assertList("/orders?orderStatus=NOWE", registered.subList(0, matching), "status_NOWE"),
                () -> assertList("/guestorders", guests, null),
                () -> assertList("/guestorders?orderStatus=NOWE", guests.subList(0, matching), null)
        );
    }

    @Test
    void shouldFetchOrdersForDifferentCustomersAndOffersInOneQuery() throws Exception {
        User otherCustomer = users.findByEmail("admin@test.com").orElseThrow();
        Offer otherOffer = offers.saveAndFlush(Offer.builder()
                .kind("Beard trim").cost(new BigDecimal("45.00")).build());
        Order first = createOrder(customer, offer, now, now.plusDays(1), OrderStatus.NOWE);
        Order second = createOrder(otherCustomer, otherOffer, now, now.plusDays(2), OrderStatus.NOWE);
        List<OrderDTO> expected = orders.saveAllAndFlush(List.of(first, second)).stream()
                .map(OrderDTOMapper::toDTO).toList();

        assertList("/orders", expected, "all");
    }

    private void assertList(String path, List<?> expected, String cacheKey) throws Exception {
        Measurement<String> read = SqlStatementRecorder.measure(() -> mvc.perform(get(path))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode actual = mapper.readTree(read.result());
        assertThat(actual.isArray()).isTrue();
        assertThat(actual.values()).containsExactlyInAnyOrderElementsOf(
                mapper.readTree(mapper.writeValueAsString(expected)).values());
        if (cacheKey != null) {
            await().untilAsserted(() -> assertThat(orderCache.get(cacheKey)).isNotNull());
            Measurement<MvcResult> cached = SqlStatementRecorder.measure(() -> mvc.perform(get(path))
                    .andExpect(status().isOk()).andExpect(content().string(read.result())).andReturn());
            assertThat(cached.statements()).containsExactly(read.statements().getFirst());
        }
        // One JWT principal lookup and one list query, including orders without a payment.
        assertThat(read.statements()).as(path).hasSize(2);
        assertThat(read.statements().getFirst()).containsIgnoringCase("from `user`");
        assertThat(read.statements().getLast())
                .containsIgnoringCase(path.startsWith("/orders") ? "from user_order" : "from guest_order");
    }

    private Payment paymentFor(int index) {
        return switch (index % 8) {
            case 0 -> cashPayment();
            case 1 -> payment(PaymentMethod.KARTA_NA_MIEJSCU, PaymentStatus.NIE_WYMAGANA);
            case 2 -> payment(PaymentMethod.BLIK_ONLINE, PaymentStatus.OCZEKUJE_NA_PLATNOSC);
            case 3 -> payment(PaymentMethod.KARTA_ONLINE, PaymentStatus.OPLACONA);
            case 4 -> null;
            case 5 -> payment(PaymentMethod.BLIK_ONLINE, PaymentStatus.NIEUDANA);
            case 6 -> payment(PaymentMethod.KARTA_ONLINE, PaymentStatus.WYGASLA);
            default -> payment(PaymentMethod.BLIK_ONLINE, PaymentStatus.ZWROCONA);
        };
    }

    /** Persists the owning payment side and the booking in a single repository transaction. */
    private Long saveOrder(int daysAhead, OrderStatus status) {
        Order order = createOrder(customer, offer, now, now.plusDays(daysAhead), status);
        Payment payment = cashPayment();
        payment.setOrder(order);
        order.setPayment(payment);
        return orders.saveAndFlush(order).getIdOrder();
    }

    /** Persists a guest booking with the offer snapshot required by the HTTP mapper. */
    private Long saveGuestOrder(int daysAhead, OrderStatus status) {
        GuestOrder order = createGuestOrder("Test", "Guest", "500600700", "guest@example.test",
                offer, now, now.plusDays(daysAhead), status);
        order.setBookedOffer(BookedOffer.from(offer));
        Payment payment = cashPayment();
        payment.setGuestOrder(order);
        order.setPayment(payment);
        return guestOrders.saveAndFlush(order).getIdGuestOrder();
    }

    private Payment cashPayment() {
        return payment(PaymentMethod.GOTOWKA, PaymentStatus.NIE_WYMAGANA);
    }

    private Payment payment(PaymentMethod method, PaymentStatus status) {
        return Payment.builder().paymentMethod(method)
                .paymentStatus(status)
                .amount(offer.getCost()).currency("PLN").createdAt(now).build();
    }
}
