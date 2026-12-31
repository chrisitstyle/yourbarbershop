package pl.barbershopproject.barbershop.guestorder;


import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import pl.barbershopproject.barbershop.offer.BookedOffer;
import pl.barbershopproject.barbershop.offer.Offer;
import pl.barbershopproject.barbershop.orderupdate.OrderUpdateTarget;
import pl.barbershopproject.barbershop.payment.Payment;
import pl.barbershopproject.barbershop.utils.OrderStatus;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_FIRST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_LAST_NAME_LENGTH;
import static pl.barbershopproject.barbershop.guestorder.validation.GuestContactConstraints.MAX_PHONE_NUMBER_LENGTH;
import static pl.barbershopproject.barbershop.validation.EmailAddressConstraints.MAX_EMAIL_LENGTH;

@Builder
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Table(name = "guest_order")
@Entity
public class GuestOrder implements OrderUpdateTarget, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    private Long idGuestOrder;

    @Column(length = MAX_FIRST_NAME_LENGTH, nullable = false)
    private String firstname;

    @Column(length = MAX_LAST_NAME_LENGTH, nullable = false)
    private String lastname;

    @Column(length = MAX_PHONE_NUMBER_LENGTH, nullable = false)
    private String phonenumber;

    @Column(length = MAX_EMAIL_LENGTH)
    private String email;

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

    @OneToOne(mappedBy = "guestOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    private Payment payment;
}
