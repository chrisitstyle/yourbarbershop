package pl.barbershopproject.barbershop.user;

import jakarta.persistence.EntityManager;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import pl.barbershopproject.barbershop.integration.AbstractRepositoryTest;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.offer.OfferRepository;
import pl.barbershopproject.barbershop.order.Order;
import pl.barbershopproject.barbershop.order.OrderRepository;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.payment.PaymentMethod;
import pl.barbershopproject.barbershop.payment.PaymentStatus;
import pl.barbershopproject.barbershop.user.mapper.UserDTOMapper;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.OrderTestEntities;
import pl.barbershopproject.barbershop.utils.testentities.UserTestEntities;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class UserRepositoryTest extends AbstractRepositoryTest {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OfferRepository offerRepository;
    @Autowired
    private OrderRepository orderRepository;

    @Test
    @DisplayName("save method should persist user to the database and assign id")
    void save_persistsUserToDatabase() {
        User user = UserTestEntities.createUser();
        user.setEmail("johndoe@saveexample.com");
        user.setIdUser(null);
        // when
        User savedUser = userRepository.save(user);
        // then
        assertThat(savedUser.getIdUser()).isNotNull();
        Optional<User> found = userRepository.findByEmail("johndoe@saveexample.com");
        assertThat(found).isPresent();
        assertThat(found.get().getFirstname()).isEqualTo("John");
    }

    @Test
    @DisplayName("existsByEmail should return true for existing email")
    void existsByEmail_existingEmail_returnsTrue() {
        // given
        User user = UserTestEntities.createUser();
        user.setEmail("johndoe@existsexample.com");
        user.setIdUser(null);
        userRepository.save(user);

        // when
        boolean result = userRepository.existsByEmail("johndoe@existsexample.com");
        // then
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("existsByEmail should return false for not existing email")
    void existsByEmail_nonExistingEmail_returnsFalse() {
        // when
        boolean result = userRepository.existsByEmail("notfound@example.com");
        // then
        assertThat(result).isFalse();
    }

    @Test
    @DisplayName("findByEmail should return user for existing email")
    void findByEmail_existingEmail_returnsUser() {
        // given
        User user = UserTestEntities.createUser();
        user.setEmail("johnwick@example.com");
        user.setIdUser(null);
        userRepository.save(user);

        // when
        Optional<User> found = userRepository.findByEmail("johnwick@example.com");
        // then
        assertThat(found).isPresent();
        assertThat(found.get().getFirstname()).isEqualTo("John");
    }

    @Test
    void lockingEmailLookupUsesTheSameComparisonAsTheRegularLookup() {
        User user = UserTestEntities.createUser();
        user.setIdUser(null);
        user.setEmail("lookup@example.com");
        userRepository.saveAndFlush(user);

        for (String email : new String[]{"lookup@example.com", "LOOKUP@example.com", "absent@example.com"}) {
            assertThat(userRepository.findForUpdateByEmail(email).map(User::getIdUser))
                    .isEqualTo(userRepository.findByEmail(email).map(User::getIdUser));
        }
    }

    @Test
    @DisplayName("findByEmail should return empty for not existing email")
    void findByEmail_nonExistingEmail_returnsEmpty() {
        // when
        Optional<User> found = userRepository.findByEmail("nonexists@example.com");
        // then
        assertThat(found).isEmpty();
    }

    @Test
    @DisplayName("Both lookups should return a user without orders")
    void findById_userWithoutOrders_returnsUserForBothLookups() {
        // given
        User user = UserTestEntities.createUser();
        user.setEmail("order@me.com");
        user.setIdUser(null);
        User savedUser = userRepository.saveAndFlush(user);
        entityManager.clear();

        // when
        Optional<User> found = userRepository.findById(savedUser.getIdUser());
        entityManager.clear();
        User withOrders = userRepository.findByIdWithOrders(savedUser.getIdUser()).orElseThrow();
        entityManager.clear();

        // then
        assertThat(found).isPresent();
        assertThat(found.get().getEmail()).isEqualTo("order@me.com");
        assertThat(withOrders.getEmail()).isEqualTo("order@me.com");
        assertThat(withOrders.getUserOrders()).isEmpty();
    }

    @Test
    void findById_missingUser_returnsEmptyForBothLookups() {
        assertThat(userRepository.findById(-1L)).isEmpty();
        assertThat(userRepository.findByIdWithOrders(-1L)).isEmpty();
    }

    @Test
    @DisplayName("findAllWithOrders should return all users")
    void findAllWithOrders_returnsAllUsers() {
        // given
        User user1 = UserTestEntities.createUser();
        user1.setIdUser(null);

        User user2 = UserTestEntities.createUser("Negan", "Smith", "negansmith@example.com", Role.ADMIN);
        user2.setIdUser(null);

        userRepository.saveAll(List.of(user1, user2));
        // when
        List<User> users = userRepository.findAllWithOrders();

        // then
        assertThat(users).isNotEmpty();
        assertThat(users).extracting(User::getEmail)
                .contains("johndoe@example.com", "negansmith@example.com");
    }

    @Test
    @DisplayName("Only findByIdWithOrders should initialize orders and offers")
    void findById_userHasOrderWithOffer_onlyExtendedLookupLoadsOrdersAndOffers() {
        // given
        User user = UserTestEntities.createUser();
        user.setIdUser(null);
        userRepository.save(user);

        Offer offer = OfferTestEntities.createOffer("strzyżenie", BigDecimal.valueOf(35.0));
        offerRepository.save(offer);

        LocalDateTime orderDate = LocalDateTime.of(2026, Month.JANUARY, 16, 15, 0);
        LocalDateTime visitDate = LocalDateTime.of(2026, Month.JANUARY, 17, 17, 0);

        Order order = OrderTestEntities.createOrder(user, offer, orderDate, visitDate, OrderStatus.NOWE);

        orderRepository.saveAndFlush(order);
        entityManager.clear();

        // when
        User standard = userRepository.findById(user.getIdUser()).orElseThrow();
        assertThat(Hibernate.isInitialized(standard.getUserOrders())).isFalse();
        entityManager.clear();

        Optional<User> found = userRepository.findByIdWithOrders(user.getIdUser());
        entityManager.clear();

        // then
        assertThat(found).isPresent();
        assertThat(Hibernate.isInitialized(found.get().getUserOrders())).isTrue();
        assertThat(found.get().getUserOrders()).hasSize(1);
        assertThat(Hibernate.isInitialized(found.get().getUserOrders().getFirst().getOffer())).isTrue();
        assertThat(UserDTOMapper.toDTO(found.get()).userOrders())
                .extracting(dto -> dto.offer().kind())
                .containsExactly(offer.getKind());
        assertThat(found.get().getUserOrders().getFirst().getOffer().getKind()).isEqualTo("strzyżenie");
    }

    @Test
    void userLookups_multipleOrders_loadEachDtoGraphInOneStatement() {
        User user = UserTestEntities.createUser();
        user.setIdUser(null);
        userRepository.save(user);
        Offer first = offerRepository.save(OfferTestEntities.createOffer("Hair", BigDecimal.TEN));
        Offer second = offerRepository.save(OfferTestEntities.createOffer("Beard", BigDecimal.ONE));
        LocalDateTime date = LocalDateTime.of(2026, 1, 16, 15, 0);
        Order withPayment = OrderTestEntities.createOrder(user, first, date, date.plusDays(1), OrderStatus.NOWE);
        withPayment.setPayment(Payment.builder()
                .order(withPayment)
                .paymentMethod(PaymentMethod.GOTOWKA)
                .paymentStatus(PaymentStatus.NIE_WYMAGANA)
                .amount(first.getCost())
                .currency("PLN")
                .createdAt(date)
                .build());
        Order other = OrderTestEntities.createOrder(user, second, date, date.plusDays(2), OrderStatus.NOWE);
        orderRepository.saveAllAndFlush(List.of(withPayment, other));
        entityManager.clear();

        StatementCounter counter = new StatementCounter();
        entityManager.unwrap(Session.class).addEventListeners(counter);
        User standard = userRepository.findById(user.getIdUser()).orElseThrow();
        assertThat(Hibernate.isInitialized(standard.getUserOrders())).isFalse();
        assertThat(counter.count).isOne();
        entityManager.clear();

        counter.count = 0;
        User detailed = userRepository.findByIdWithOrders(user.getIdUser()).orElseThrow();
        entityManager.clear();
        var orders = UserDTOMapper.toDTO(detailed).userOrders();
        assertThat(orders).extracting(dto -> dto.offer().kind())
                .containsExactlyInAnyOrder(first.getKind(), second.getKind());
        assertThat(orders).extracting(dto -> dto.paymentStatus())
                .containsExactlyInAnyOrder(PaymentStatus.NIE_WYMAGANA, null);
        assertThat(counter.count).isOne();

        counter.count = 0;
        List<User> users = userRepository.findAllWithOrders();
        entityManager.clear();
        assertThat(users).filteredOn(u -> u.getIdUser().equals(user.getIdUser()))
                .singleElement().satisfies(u -> assertThat(UserDTOMapper.toDTO(u).userOrders())
                        .extracting(dto -> dto.offer().kind())
                        .containsExactlyInAnyOrder(first.getKind(), second.getKind()));
        assertThat(counter.count).isOne();
    }

    private static class StatementCounter implements SessionEventListener {
        private int count;

        @Override
        public void jdbcPrepareStatementStart() {
            count++;
        }
    }

    @Test
    @DisplayName("deleteById should remove user from repository")
    void deleteById_removesUser() {
        // given
        User user = UserTestEntities.createUser();
        user.setIdUser(null);
        User savedUser = userRepository.save(user);
        Long userId = savedUser.getIdUser();
        // when
        userRepository.deleteById(userId);
        // then
        Optional<User> found = userRepository.findById(userId);
        assertThat(found).isEmpty();
    }
}
