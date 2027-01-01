package pl.barbershopproject.barbershop.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import pl.barbershopproject.barbershop.user.dto.CurrentUserResponseDTO;
import pl.barbershopproject.barbershop.user.dto.UserCreationDTO;
import pl.barbershopproject.barbershop.user.dto.UserDTO;
import pl.barbershopproject.barbershop.user.dto.UserProfileUpdateRequestDTO;
import pl.barbershopproject.barbershop.user.dto.UserResponseDTO;

import java.net.URI;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/users")
@Tag(name = "Users", description = "Management of user profiles and application users list")
public class UserController {

    private final UserService userService;

    @Operation(summary = "Create a user account as an administrator")
    @ApiResponse(responseCode = "201", description = "User created",
            headers = @Header(name = HttpHeaders.LOCATION, required = true, description = "URL of the created user",
                    schema = @Schema(type = "string", format = "uri")))
    @ApiResponse(responseCode = "400", description = "Invalid input data")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired JWT", content = @Content)
    @ApiResponse(responseCode = "403", description = "Administrator role required", content = @Content)
    @ApiResponse(responseCode = "422", description = "Email already exists in the system")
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
    @ApiResponse(responseCode = "401", description = "Unauthorized - User is not authenticated")
    @ApiResponse(responseCode = "404", description = "User not found")
    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponseDTO> getCurrentUser() {
        return ResponseEntity.ok(userService.getCurrentUser());
    }

    @Operation(summary = "Get a list of all users")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved list of users")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Access restricted to administrators")
    @GetMapping
    public List<UserDTO> getAllUsers() {
        return userService.getAllUsers();
    }

    @Operation(summary = "Get a user by ID")
    @ApiResponse(responseCode = "200", description = "Successfully retrieved user data")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Insufficient permissions to view this user")
    @ApiResponse(responseCode = "404", description = "User not found with the provided ID")
    @GetMapping("/{idUser}")
    public UserDTO getSingleUser(@PathVariable Long idUser) {
        return userService.getUserById(idUser);
    }

    @Operation(summary = "Update user profile data")
    @ApiResponse(responseCode = "200", description = "User profile successfully updated")
    @ApiResponse(responseCode = "400", description = "Invalid input data provided")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Insufficient permissions to update this user profile")
    @ApiResponse(responseCode = "404", description = "User not found with the provided ID")
    @ApiResponse(responseCode = "422", description = "Email already exists in the system")
    @PutMapping("/{idUser}")
    public UserDTO updateUser(@Valid @RequestBody UserProfileUpdateRequestDTO updatedUser, @PathVariable Long idUser) {
        return userService.updateUser(updatedUser, idUser);
    }

    /** Deletes an account without order history, subject to the existing account restrictions. */
    @Operation(summary = "Delete a user account without order history")
    @ApiResponse(responseCode = "204", description = "User account successfully deleted")
    @ApiResponse(responseCode = "401", description = "Unauthorized - Missing or invalid token")
    @ApiResponse(responseCode = "403", description = "Forbidden - Attempted self-deletion or missing admin permissions")
    @ApiResponse(responseCode = "404", description = "User not found with the provided ID")
    @ApiResponse(responseCode = "409", description = "The account has orders or a password reset token")
    @DeleteMapping("/{idUser}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUserById(@PathVariable Long idUser) {
        userService.deleteUserById(idUser);
    }
}
