package pl.barbershopproject.barbershop.order;


import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.user.User;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

@Builder
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Table(name = "user_order")
@Entity
public class Order implements OrderUpdateTarget, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    private Long idOrder;
    @ManyToOne
    @JoinColumn(name = "id_user")
    @JsonIgnoreProperties({"userOrders", "enabled", "authorities", "accountNonLocked", "credentialsNonExpired", "accountNonExpired", "password", "role"})
    private User user;
    @ManyToOne
    @JoinColumn(name = "id_offer")
    private Offer offer;

    /**
     * Stores the historical name, price, service duration and technical buffer of the offer selected
     * for this order.
     */
    @Embedded
    private BookedOffer bookedOffer;

    @Column(name = "order_date")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime orderDate;

    @Column(name = "visit_date")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime visitDate;

    @Version
    private long version;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_status")
    private OrderStatus orderStatus;

    @OneToOne(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private Payment payment;
}
