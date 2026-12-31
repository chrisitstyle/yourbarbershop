package pl.barbershopproject.barbershop.offer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import pl.barbershopproject.barbershop.config.JwtAuthFilter;
import pl.barbershopproject.barbershop.config.JwtService;
import pl.barbershopproject.barbershop.offer.dto.OfferCreationRequestDTO;
import pl.barbershopproject.barbershop.offer.dto.OfferUpdateRequestDTO;
import pl.barbershopproject.barbershop.utils.TestClockConfig;
import pl.barbershopproject.barbershop.utils.testentities.OfferTestEntities;
import pl.barbershopproject.barbershop.valkey.FixedWindowCounter;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

@WebMvcTest(controllers = OfferController.class,
        excludeAutoConfiguration = {
                OAuth2ClientWebSecurityAutoConfiguration.class
        }
)
@AutoConfigureMockMvc(addFilters = false)
@Import(TestClockConfig.class)
class OfferControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private OfferService offerService;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private JwtAuthFilter jwtAuthFilter;

    @MockitoBean
    private FixedWindowCounter fixedWindowCounter;

    @Test
    void addOffer_ReturnsSavedOffer() throws Exception {

        OfferCreationRequestDTO creationRequest = new OfferCreationRequestDTO(
                "test_kind",
                BigDecimal.valueOf(120)
        );

        Offer savedOffer = OfferTestEntities.createOffer();

        when(offerService.addOffer(any(OfferCreationRequestDTO.class))).thenReturn(savedOffer);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/offers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(creationRequest)))
                .andExpect(MockMvcResultMatchers.status().isCreated())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idOffer").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.kind").value("test_kind"))
                .andExpect(MockMvcResultMatchers.header().exists("Location"));

    }

    @Test
    void getAllOffers_ReturnsAllOffers() throws Exception {
        Offer offer = OfferTestEntities.createOffer();
        List<Offer> offersList = List.of(offer);

        when(offerService.getAllOffers()).thenReturn(offersList);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/offers"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].idOffer").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].durationMinutes").value(30))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].bufferMinutes").value(0))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].kind").value("test_kind"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].cost").value(120));


    }

    @Test
    void getOfferById_ReturnsOffer() throws Exception {
        Offer offer = OfferTestEntities.createOffer();
        offer.setDurationMinutes(35);
        offer.setBufferMinutes(10);

        when(offerService.getSingleOffer(1L)).thenReturn(offer);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/offers/1"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.durationMinutes").value(35))
                .andExpect(MockMvcResultMatchers.jsonPath("$.bufferMinutes").value(10))
                .andExpect(MockMvcResultMatchers.jsonPath("$.idOffer").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.kind").value("test_kind"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.cost").value(120));
    }

    @Test
    void updateOffer_ReturnsUpdatedOffer() throws Exception {
        OfferUpdateRequestDTO updateRequest = new OfferUpdateRequestDTO(
                "updated_kind",
                BigDecimal.valueOf(120)
        );

        Offer updatedOffer = OfferTestEntities.createOffer();
        updatedOffer.setKind("updated_kind");

        when(offerService.updateOffer(any(OfferUpdateRequestDTO.class), eq(1L)))
                .thenReturn(updatedOffer);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.put("/offers/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.idOffer").value(1L))
                .andExpect(MockMvcResultMatchers.jsonPath("$.kind").value("updated_kind"));

    }

    @Test
    void deleteOfferById_ReturnsNoContent() throws Exception {
        doNothing().when(offerService).deleteOfferById(1L);

        // when then
        mockMvc.perform(MockMvcRequestBuilders.delete("/offers/1"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    @Test
    void getSingleOffer_ReturnsNotFound_WhenNoSuchElementException() throws Exception {
        // given
        when(offerService.getSingleOffer(99L))
                .thenThrow(new NoSuchElementException("Offer not found"));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.get("/offers/99"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message").value("Offer not found"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("NOT_FOUND"));
    }

    @Test
    void invalidOfferReturnsFieldMessages() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/offers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.kind").value("Rodzaj jest wymagany"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.cost").value("Cena jest wymagana"));
    }

    @Test
    void addOffer_ReturnsBadRequest_WhenIllegalArgumentException() throws Exception {
        // given
        OfferCreationRequestDTO invalidOffer = new OfferCreationRequestDTO(
                "invalid_kind",
                BigDecimal.valueOf(120)
        );

        when(offerService.addOffer(any(OfferCreationRequestDTO.class)))
                .thenThrow(new IllegalArgumentException("Invalid offer data"));

        // when then
        mockMvc.perform(MockMvcRequestBuilders.post("/offers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidOffer)))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.message").value("Invalid offer data"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("BAD_REQUEST"));
    }
}
