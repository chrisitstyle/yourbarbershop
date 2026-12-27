package pl.barbershopproject.barbershop.offer;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OfferRepository extends JpaRepository<Offer, Long> {
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select o from Offer o where o.idOffer = :id")
    Optional<Offer> findForBooking(Long id);
}

