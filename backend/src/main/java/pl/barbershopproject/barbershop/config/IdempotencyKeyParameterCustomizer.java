package pl.barbershopproject.barbershop.config;

import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.ParameterCustomizer;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import pl.barbershopproject.barbershop.idempotency.ValidIdempotencyKey;

/**
 * Documents that an idempotency key cannot be empty.
 *
 * <p>Springdoc derives {@code minLength: 0} from the key's {@code @Size} constraint,
 * which overrides the minimum declared in {@code @Schema}.</p>
 */
@Component
class IdempotencyKeyParameterCustomizer implements ParameterCustomizer {

    private static final int MIN_KEY_LENGTH = 1;

    /**
     * @param parameter generated parameter, or {@code null} if it is hidden
     * @param methodParameter controller argument described by the parameter
     * @return the same parameter, changed only when it is a validated idempotency key
     */
    @Override
    public Parameter customize(Parameter parameter, MethodParameter methodParameter) {
        if (parameter == null || !methodParameter.hasParameterAnnotation(ValidIdempotencyKey.class)) {
            return parameter;
        }

        Schema<?> keySchema = parameter.getSchema();
        if (keySchema != null) {
            keySchema.setMinLength(MIN_KEY_LENGTH);
        }
        return parameter;
    }
}
