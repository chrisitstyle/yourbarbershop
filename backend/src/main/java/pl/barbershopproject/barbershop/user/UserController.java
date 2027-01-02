package pl.barbershopproject.barbershop.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import pl.barbershopproject.barbershop.config.openapi.AdministratorAccessDocumentation;
import pl.barbershopproject.barbershop.config.openapi.FieldErrors;
import pl.barbershopproject.barbershop.config.openapi.StandardError;
import pl.barbershopproject.barbershop.exception.ErrorDTO;
import pl.barbershopproject.barbershop.user.dto.CurrentUserResponseDTO;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;
import pl.barbershopproject.barbershop.user.dto.UserDTO;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.user.dto.UserResponseDTO;

import java.net.URI;
import java.util.List;

import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.FOREIGN_ACCOUNT;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.MISSING_EMAIL;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.OWN_ACCOUNT_DELETION;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.PASSWORD_TOO_LONG;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.STANDARD_BAD_REQUEST;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNKNOWN_ROLE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.UNREADABLE_USER_ID;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorExamples.USER_WITH_ORDERS;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.AUTHENTICATION_REQUIRED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.EMAIL_ALREADY_USED;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.UNEXPECTED_FAILURE;
import static pl.barbershopproject.barbershop.config.openapi.OpenApiErrorResponses.USER_NOT_FOUND;

@RestController
@RequiredArgsConstructor
@RequestMapping("/users")
@Tag(name = "Users", description = "User accounts and profiles, including the profile of the signed-in user")
public class UserController {

    private final UserService userService;

    @Operation(summary = "Create a user account as an administrator")
    @ApiResponse(responseCode = "201", description = "User created",
            headers = @Header(name = HttpHeaders.LOCATION, required = true, description = "URL of the created user",
                    schema = @Schema(type = "string", format = "uri")))
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), an unknown role "
            + "or a password longer than 72 bytes (ErrorDTO), or a missing or malformed JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_EMAIL),
                            @ExampleObject(name = "Unknown role", value = UNKNOWN_ROLE),
                            @ExampleObject(name = "Password too long", value = PASSWORD_TOO_LONG),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "422", ref = EMAIL_ALREADY_USED)
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @PostMapping
    public ResponseEntity<UserResponseDTO> addUser(@Valid @RequestBody UserCreationDTO userCreationDTO) {
        UserResponseDTO savedUser = userService.addUser(userCreationDTO);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(savedUser.idUser())
                .toUri();

        return ResponseEntity.created(location).body(savedUser);
    }

    @Operation(summary = "Get information about the currently logged-in user")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved current user details")
    @ApiResponse(responseCode = "401", ref = AUTHENTICATION_REQUIRED)
    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponseDTO> getCurrentUser() {
        return ResponseEntity.ok(userService.getCurrentUser());
    }

    @Operation(summary = "Get a list of all users")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved list of users")
    @AdministratorAccessDocumentation
    @GetMapping
    public List<UserDTO> getAllUsers() {
        return userService.getAllUsers();
    }

    @Operation(summary = "Get a user by ID")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved user data")
    @ApiResponse(responseCode = "400", description = "The user ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_USER_ID)))
    @ApiResponse(responseCode = "401", ref = AUTHENTICATION_REQUIRED)
    @ApiResponse(responseCode = "403", description = "Customers can read only their own account",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Another account", value = FOREIGN_ACCOUNT)))
    @ApiResponse(responseCode = "404", ref = USER_NOT_FOUND)
    @GetMapping("/{idUser}")
    public UserDTO getSingleUser(
            @Parameter(description = "User account ID", example = "5") @PathVariable Long idUser) {
        return userService.getUserById(idUser);
    }

    @Operation(summary = "Update user profile data")
    @ApiResponse(responseCode = "200", description = "User profile successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid fields (map of messages), an unreadable ID "
            + "(ErrorDTO), or a missing or malformed JSON body (StandardError)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(anyOf = {FieldErrors.class, ErrorDTO.class, StandardError.class}),
                    examples = {
                            @ExampleObject(name = "Invalid fields", value = MISSING_EMAIL),
                            @ExampleObject(name = "Unreadable value", value = UNREADABLE_USER_ID),
                            @ExampleObject(name = "Malformed JSON", value = STANDARD_BAD_REQUEST)
                    }))
    @AdministratorAccessDocumentation
    @ApiResponse(responseCode = "404", ref = USER_NOT_FOUND)
    @ApiResponse(responseCode = "422", ref = EMAIL_ALREADY_USED)
    @ApiResponse(responseCode = "500", ref = UNEXPECTED_FAILURE)
    @PutMapping("/{idUser}")
    public UserDTO updateUser(
            @Valid @RequestBody UserProfileUpdateRequestDTO updatedUser,
            @Parameter(description = "User account ID", example = "5") @PathVariable Long idUser) {
        return userService.updateUser(updatedUser, idUser);
    }

    /** Deletes an account without order history, subject to the existing account restrictions. */
    @Operation(summary = "Delete a user account without order history")
    @ApiResponse(responseCode = "204", description = "User account successfully deleted")
    @ApiResponse(responseCode = "400", description = "The user ID cannot be read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Unreadable value", value = UNREADABLE_USER_ID)))
    @ApiResponse(responseCode = "401", ref = AUTHENTICATION_REQUIRED)
    @ApiResponse(responseCode = "403", description = "Administrators cannot delete their own account (ErrorDTO). "
            + "The body is empty if the administrator role is missing",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Own account", value = OWN_ACCOUNT_DELETION)))
    @ApiResponse(responseCode = "404", ref = USER_NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "The account has orders or a password reset token",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ErrorDTO.class),
                    examples = @ExampleObject(name = "Account with orders", value = USER_WITH_ORDERS)))
    @DeleteMapping("/{idUser}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUserById(
            @Parameter(description = "User account ID", example = "5") @PathVariable Long idUser) {
        userService.deleteUserById(idUser);
    }
}
