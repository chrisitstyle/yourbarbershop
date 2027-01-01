package pl.barbershopproject.barbershop.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

/**
 * Documents that a Stripe support case reference cannot be empty.
 *
 * <p>Swagger derives {@code minLength: 0} from the field's {@code @Size} constraint,
 * which overrides both {@code @NotBlank} and the minimum declared in {@code @Schema}.</p>
 */
@Component
class StripeSupportCaseOpenApiCustomizer implements OpenApiCustomizer {

    private static final String EVIDENCE_SCHEMA = "AbsenceEvidence";
    private static final String SUPPORT_CASE_PROPERTY = "stripeSupportCase";
    private static final int MIN_SUPPORT_CASE_LENGTH = 1;

    /** @param openApi generated document in which only the support case reference is corrected */
    @Override
    public void customise(OpenAPI openApi) {
        Schema<?> evidence = openApi.getComponents().getSchemas().get(EVIDENCE_SCHEMA);
        if (evidence == null) {
            return;
        }

        Schema<?> supportCase = evidence.getProperties().get(SUPPORT_CASE_PROPERTY);
        supportCase.setMinLength(MIN_SUPPORT_CASE_LENGTH);
    }
}
