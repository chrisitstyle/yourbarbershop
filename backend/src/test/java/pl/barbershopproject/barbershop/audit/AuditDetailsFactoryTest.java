package pl.barbershopproject.barbershop.audit;

import org.junit.jupiter.api.Test;
import pl.barbershopproject.barbershop.user.Role;
import pl.barbershopproject.barbershop.utils.OrderStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditDetailsFactoryTest {

    private final ObjectMapper json = new ObjectMapper();
    private final AuditDetailsFactory details = new AuditDetailsFactory(json);

    @Test
    void includesOnlySelectedUserFieldsAndEscapesText() {
        assertDetails("""
                {"email":"admin@example.org","role":"ADMIN"}
                """, details.userCreated("admin@example.org", Role.ADMIN));

        String name = "Łukasz \"Żółć\"\\\n\t東京 ✂";
        assertEquals(json.createObjectNode().put("email", "a@example.org")
                        .put("firstname", name).put("lastname", ""),
                json.readTree(details.userUpdated("a@example.org", name, "")));
    }

    @Test
    void preservesLegacyNullTypes() {
        assertDetails("""
                {"kind":"null","cost":null}
                """, details.offerCreated(null, null));
        assertDetails("""
                {"email":"","firstname":"null","lastname":"null"}
                """, details.userUpdated("", null, null));
    }

    @Test
    void preservesNumericOfferCosts() {
        assertDetails("""
                {"kind":"Cut","cost":12.5}
                """, details.offerCreated("Cut", new BigDecimal("12.50")));
        assertDetails("""
                {"oldKind":"Cut","newKind":"Trim","oldCost":12.5,"newCost":9.99}
                """, details.offerUpdated("Cut", "Trim", new BigDecimal("12.50"), new BigDecimal("9.99")));
    }

    @Test
    void preservesStatusAndVisitDateText() {
        var visit = LocalDateTime.of(2026, 2, 1, 10, 30);
        assertDetails("""
                {"offerKind":"Cut","cost":12.5,"visitDate":"2026-02-01T10:30"}
                """, details.orderCreated("Cut", new BigDecimal("12.50"), visit));
        assertDetails("""
                {"oldOrderStatus":"NOWE","newStatus":"ANULOWANE","visitDate":"2026-02-01T10:30"}
                """, details.orderUpdated(OrderStatus.NOWE, OrderStatus.ANULOWANE, visit));
    }

    @Test
    void propagatesSerializationFailure() {
        var mapper = mock(ObjectMapper.class);
        when(mapper.createObjectNode()).thenReturn(json.createObjectNode());
        var failure = mock(JacksonException.class);
        when(mapper.writeValueAsString(any())).thenThrow(failure);

        var factory = new AuditDetailsFactory(mapper);
        assertSame(failure, assertThrows(JacksonException.class, () -> factory.userUpdated("", "", "")));
    }

    private void assertDetails(String expected, String actual) {
        assertEquals(json.readTree(expected), json.readTree(actual));
    }
}
