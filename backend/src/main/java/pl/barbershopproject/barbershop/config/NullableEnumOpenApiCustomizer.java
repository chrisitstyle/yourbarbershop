package pl.barbershopproject.barbershop.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Adds {@code null} to the values of enum properties explicitly declared as nullable.
 *
 * <p>In OpenAPI 3.1 a value must satisfy both {@code type} and {@code enum}. Swagger annotations
 * can add {@code null} to the type but not to the enum, so a null value would violate the schema.</p>
 */
@Component
class NullableEnumOpenApiCustomizer implements OpenApiCustomizer {

    private static final String NULL_TYPE = "null";

    /** @param openApi generated document whose component properties are corrected in place */
    @Override
    public void customise(OpenAPI openApi) {
        for (Schema<?> component : openApi.getComponents().getSchemas().values()) {
            Map<String, Schema> properties = component.getProperties();
            if (properties != null) {
                for (Schema<?> property : properties.values()) {
                    allowNullValue(property);
                }
            }
        }
    }

    private static <T> void allowNullValue(Schema<T> property) {
        List<T> declaredValues = property.getEnum();
        boolean nullable = property.getTypes() != null && property.getTypes().contains(NULL_TYPE);
        if (declaredValues == null || !nullable || declaredValues.stream().anyMatch(Objects::isNull)) {
            return;
        }

        List<T> nullableValues = new ArrayList<>(declaredValues);
        nullableValues.add(null);
        property.setEnum(nullableValues);
    }
}
