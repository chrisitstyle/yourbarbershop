package pl.barbershopproject.barbershop.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;

/**
 * Customer summary embedded in an order. An absent account is represented by a null summary.
 *
 * @param idUser linked account identifier
 * @param firstname customer's first name
 * @param lastname customer's last name
 * @param email customer's email address
 */
@Schema(description = "Linked customer information, or null for an unlinked order", types = {"object", "null"})
public record UserInOrderDTO(
        @Schema(description = "User ID", example = "1")
        Long idUser,

        @Schema(description = "User first name", example = "John")
        String firstname,

        @Schema(description = "User last name", example = "Doe")
        String lastname,

        @Schema(description = "User email address", example = "john.doe@example.com")
        String email
) implements Serializable {
}
