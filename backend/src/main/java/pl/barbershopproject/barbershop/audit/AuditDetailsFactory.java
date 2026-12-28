package pl.barbershopproject.barbershop.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
public class AuditDetailsFactory {

    private final ObjectMapper json;

    // Preserve the legacy %s representation of text fields, including the literal "null".
    public String userCreated(String email, Role role) {
        return json.writeValueAsString(json.createObjectNode()
                .put("email", String.valueOf(email))
                .put("role", String.valueOf(role)));
    }

    public String userUpdated(String email, String firstname, String lastname) {
        return json.writeValueAsString(json.createObjectNode()
                .put("email", String.valueOf(email))
                .put("firstname", String.valueOf(firstname))
                .put("lastname", String.valueOf(lastname)));
    }

    public String offerCreated(String kind, BigDecimal cost) {
        return json.writeValueAsString(json.createObjectNode()
                .put("kind", String.valueOf(kind))
                .put("cost", cost));
    }

    public String offerUpdated(String oldKind, String newKind, BigDecimal oldCost, BigDecimal newCost) {
        return json.writeValueAsString(json.createObjectNode()
                .put("oldKind", String.valueOf(oldKind))
                .put("newKind", String.valueOf(newKind))
                .put("oldCost", oldCost)
                .put("newCost", newCost));
    }

    public String orderCreated(String offerKind, BigDecimal cost, LocalDateTime visitDate) {
        return json.writeValueAsString(json.createObjectNode()
                .put("offerKind", String.valueOf(offerKind))
                .put("cost", cost)
                .put("visitDate", String.valueOf(visitDate)));
    }

    public String orderUpdated(OrderStatus oldOrderStatus, OrderStatus newStatus, LocalDateTime visitDate) {
        return orderUpdated(oldOrderStatus, newStatus, visitDate, visitDate);
    }

    public String orderUpdated(OrderStatus oldOrderStatus, OrderStatus newStatus,
                               LocalDateTime visitDate, LocalDateTime previousStart) {
        var details = json.createObjectNode()
                .put("oldOrderStatus", String.valueOf(oldOrderStatus))
                .put("newStatus", String.valueOf(newStatus))
                .put("visitDate", String.valueOf(visitDate));
        if (!java.util.Objects.equals(previousStart, visitDate)) {
            details.put("previousStart", String.valueOf(previousStart));
        }
        return json.writeValueAsString(details);
    }
}
